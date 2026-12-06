package app.mertalisahin.extension.instagram;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.view.View;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Compares your Following list with the copy saved by the previous check. Accounts that vanished
 * and whose profile now comes back as "not found" blocked you, or deactivated/deleted their account.
 */
@SuppressWarnings("unused")
public class BlockCheck {
    private static final String TAG = "BlockCheck";
    private static final long INTERVAL_MS = 6 * 60 * 60 * 1000L;
    private static final int MAX_PAGES = 100;
    private static final int MAX_LOOKUPS = 30;
    private static final String USER_SESSION = "com.instagram.common.session.UserSession";
    private static final String FOLLOW_LIST_DATA = "com.instagram.follow.analytics.FollowListData";

    private static final AtomicBoolean running = new AtomicBoolean();
    private static String[] names;
    private static Field sessionField, listTypeField, configField, dataField;
    private static boolean unresolvable;

    /** Replaced at patch time with Instagram's obfuscated names, one per line (see BlockCheckPatch). */
    private static String names() {
        return "";
    }

    private static String name(int index) {
        if (names == null) names = names().split("\n");
        return names[index];
    }

    // Called for every row of every followers/following list.
    public static void onRowBound(Object binder, int position, View row) {
        try {
            Object session = ownFollowingSession(binder);
            if (session == null) return;
            String myId = (String) session.getClass().getMethod("getUserId").invoke(session);
            SharedPreferences prefs = row.getContext().getSharedPreferences("mertalisahin_block_check", Context.MODE_PRIVATE);
            showPending(row, prefs, myId);
            if (System.currentTimeMillis() - prefs.getLong("last_" + myId, 0) < INTERVAL_MS) return;
            if (!running.compareAndSet(false, true)) return;
            new Thread(() -> {
                try {
                    if (check(session, myId, prefs)) row.post(() -> showPending(row, prefs, myId));
                } catch (Throwable e) {
                    Log.e(TAG, "Check failed, will retry next time", e);
                } finally {
                    running.set(false);
                }
            }, TAG).start();
        } catch (Exception e) {
            Log.e(TAG, "Failed to bind", e);
        }
    }

    /** The session if this row belongs to the logged-in user's own Following list, else null. */
    private static Object ownFollowingSession(Object binder) throws Exception {
        if (unresolvable) return null;
        if (sessionField == null && !resolveFields(binder.getClass())) {
            unresolvable = true;
            Log.e(TAG, "Follow list binder layout not recognised");
            return null;
        }
        Object listType = listTypeField.get(binder);
        if (!(listType instanceof Enum) || !"FOLLOWING".equals(((Enum<?>) listType).name())) return null;
        Object session = sessionField.get(binder);
        Object config = configField.get(binder);
        Object data = config == null ? null : dataField.get(config);
        if (session == null || data == null) return null;
        String myId = (String) session.getClass().getMethod("getUserId").invoke(session);
        // FollowListData holds the id of the profile whose list this is among its String fields.
        for (Field f : data.getClass().getDeclaredFields()) {
            if (f.getType() != String.class) continue;
            f.setAccessible(true);
            if (myId.equals(f.get(data))) return session;
        }
        return null;
    }

    private static boolean resolveFields(Class<?> binderClass) {
        for (Field f : binderClass.getDeclaredFields()) {
            Class<?> type = f.getType();
            if (type.getName().equals(USER_SESSION)) sessionField = f;
            else if (type.isEnum() && hasConstant(type, "FOLLOWING")) listTypeField = f;
            else if (!type.isPrimitive() && !type.getName().startsWith("java.") && !type.getName().startsWith("android.")) {
                for (Field inner : type.getDeclaredFields()) {
                    if (inner.getType().getName().equals(FOLLOW_LIST_DATA)) {
                        configField = f;
                        dataField = inner;
                    }
                }
            }
        }
        if (sessionField == null || listTypeField == null || configField == null) {
            sessionField = null;
            return false;
        }
        sessionField.setAccessible(true);
        listTypeField.setAccessible(true);
        configField.setAccessible(true);
        dataField.setAccessible(true);
        return true;
    }

    private static boolean hasConstant(Class<?> enumType, String name) {
        for (Object constant : enumType.getEnumConstants()) {
            if (((Enum<?>) constant).name().equals(name)) return true;
        }
        return false;
    }

    /** Runs one check on a background thread. Returns true if it found something to report. */
    private static boolean check(Object session, String myId, SharedPreferences prefs) throws Exception {
        Map<String, String> following = fetchFollowing(session, myId);
        if (following == null || following.isEmpty()) return false;

        String saved = prefs.getString("snapshot_" + myId, null);
        List<String> found = new ArrayList<>();
        if (saved != null) {
            JSONObject old = new JSONObject(saved);
            List<String> missing = new ArrayList<>();
            for (Iterator<String> it = old.keys(); it.hasNext(); ) {
                String id = it.next();
                if (!following.containsKey(id)) missing.add(id);
            }
            if (!missing.isEmpty()) {
                // A lookup of someone still followed must succeed, or "not found" can't be trusted.
                if (fetchUser(session, following.keySet().iterator().next()) == null) return false;
                for (int i = 0; i < missing.size(); i++) {
                    String id = missing.get(i);
                    // Over the limit: keep them in the snapshot so the next check looks them up.
                    if (i >= MAX_LOOKUPS) following.put(id, old.getString(id));
                    else if (fetchUser(session, id) == null) found.add("@" + old.getString(id));
                }
            }
        }

        SharedPreferences.Editor editor = prefs.edit()
                .putString("snapshot_" + myId, new JSONObject(following).toString())
                .putLong("last_" + myId, System.currentTimeMillis());
        if (!found.isEmpty()) {
            String pending = prefs.getString("pending_" + myId, "");
            editor.putString("pending_" + myId, pending + String.join("\n", found) + "\n");
        }
        editor.apply();
        return !found.isEmpty();
    }

    /** Id to username for everyone you follow, or null if any page failed. */
    private static Map<String, String> fetchFollowing(Object session, String myId) throws Exception {
        Map<String, String> following = new LinkedHashMap<>();
        String maxId = null;
        for (int page = 0; page < MAX_PAGES; page++) {
            Object request = invoke(Class.forName(name(0)), name(1), session,
                    "friendships/" + myId + "/following/", null, null, maxId, null, null, 0, false, false, false, false);
            FollowingPageCallback callback = new FollowingPageCallback();
            invoke(request, name(2), callback);
            invoke(Class.forName(name(3)), name(4), request);
            if (callback.response == null) return null;

            for (Object user : (List<?>) invoke(callback.response, "getItems")) {
                following.put((String) invoke(user, name(7)), (String) invoke(user, name(6)));
            }
            String next = (String) invoke(callback.response, name(5));
            if (next == null || next.isEmpty() || next.equals(maxId)) return following;
            maxId = next;
        }
        return null;
    }

    /** The profile, or null when Instagram answers with an error such as "User not found". Throws on network failure. */
    private static Object fetchUser(Object session, String id) throws Exception {
        Class<?> repository = Class.forName(name(8));
        for (Field f : repository.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == repository) {
                f.setAccessible(true);
                return invoke(f.get(null), name(9), session, id);
            }
        }
        throw new IllegalStateException("Profile repository instance not found");
    }

    private static void showPending(View row, SharedPreferences prefs, String myId) {
        String pending = prefs.getString("pending_" + myId, null);
        if (pending == null || !row.isAttachedToWindow()) return;
        try {
            new AlertDialog.Builder(row.getContext())
                    .setTitle("Possibly blocked you")
                    .setMessage("These accounts disappeared from your Following and their profiles can no longer be found. "
                            + "They blocked you, or deactivated or deleted their account.\n\n" + pending.trim())
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            prefs.edit().remove("pending_" + myId).apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed to show result, will retry", e);
        }
    }

    /** Calls a method by name and the types of its arguments; a Class target means a static call. */
    private static Object invoke(Object target, String methodName, Object... args) throws Exception {
        Class<?> type = target instanceof Class ? (Class<?>) target : target.getClass();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodName) || !accepts(m.getParameterTypes(), args)) continue;
                m.setAccessible(true);
                try {
                    return m.invoke(target instanceof Class ? null : target, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                }
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + methodName);
    }

    private static boolean accepts(Class<?>[] params, Object[] args) {
        if (params.length != args.length) return false;
        for (int i = 0; i < params.length; i++) {
            if (args[i] != null && !params[i].isPrimitive() && !params[i].isInstance(args[i])) return false;
        }
        return true;
    }
}
