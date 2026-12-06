package app.mertalisahin.extension.instagram;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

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
import java.util.WeakHashMap;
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
    // Each follow list on screen (e.g. both tabs of a pager) and the Filter button floating over it.
    private static final Map<View, TextView> filterPills = new WeakHashMap<>();
    // Not persisted: a filter silently left on after a restart would look like missing accounts.
    private static final String[] FILTERS = {"All", "Private", "Public", "Verified"};
    private static int filter;

    /** Replaced at patch time with Instagram's obfuscated names, one per line (see BlockCheckPatch). */
    private static String names() {
        return "";
    }

    private static String name(int index) {
        if (names == null) names = names().split("\n");
        return names[index];
    }

    // Called for every row of every followers/following list: the filter applies to all of them,
    // the block check only to the logged-in user's own Following list.
    public static void onRowBound(Object binder, int position, View row, Object user) {
        try {
            setRowShown(row, matchesFilter(user));
            Object session = ownFollowingSession(binder);
            if (session == null) {
                row.post(() -> addButton(row, null, null, null));
                return;
            }
            String myId = (String) session.getClass().getMethod("getUserId").invoke(session);
            SharedPreferences prefs = row.getContext().getSharedPreferences("mertalisahin_block_check", Context.MODE_PRIVATE);
            showPending(row, prefs, myId);
            // Rows are bound before ListView attaches them, so the list is only known after this.
            row.post(() -> addButton(row, session, myId, prefs));
            if (System.currentTimeMillis() - prefs.getLong("last_" + myId, 0) < INTERVAL_MS) return;
            if (!running.compareAndSet(false, true)) return;
            new Thread(() -> {
                try {
                    List<String> found = check(session, myId, prefs);
                    if (found != null && !found.isEmpty()) row.post(() -> showPending(row, prefs, myId));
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

    /**
     * Runs one check on a background thread and adds what it found to the pending report.
     * Returns the accounts found, or null if the check could not complete (nothing is saved then).
     */
    private static List<String> check(Object session, String myId, SharedPreferences prefs) throws Exception {
        Map<String, String> following = fetchFollowing(session, myId);
        if (following == null || following.isEmpty()) return null;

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
                if (fetchUser(session, following.keySet().iterator().next()) == null) return null;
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
        return found;
    }

    private static boolean matchesFilter(Object user) {
        if (filter == 0) return true;
        try {
            if (filter == 3) return Boolean.TRUE.equals(invoke(user, name(11)));
            return (filter == 1) == Boolean.TRUE.equals(invoke(user, name(10)));
        } catch (Exception e) {
            Log.e(TAG, "Failed to read row user", e);
            return true;
        }
    }

    // ListView measures a 0 height freely, so a filtered-out row is 1px tall and invisible.
    private static void setRowShown(View row, boolean shown) {
        ViewGroup.LayoutParams params = row.getLayoutParams();
        if (shown) {
            if (params == null || params.height != 1) return;
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            row.setLayoutParams(params);
            row.setVisibility(View.VISIBLE);
        } else {
            if (params == null) params = new AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
            params.height = 1;
            row.setLayoutParams(params);
            row.setVisibility(View.INVISIBLE);
        }
    }

    private static TextView pill(Context context, String text, float density) {
        TextView pill = new TextView(context);
        pill.setText(text);
        pill.setTextColor(Color.WHITE);
        pill.setTextSize(14);
        pill.setGravity(Gravity.CENTER);
        int padH = Math.round(16 * density), padV = Math.round(10 * density);
        pill.setPadding(padH, padV, padH, padV);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xE6262626);
        background.setCornerRadius(24 * density);
        pill.setBackground(background);
        pill.setElevation(6 * density);
        return pill;
    }

    /**
     * Floating Filter button over a follow list, plus Check blocks when it is the own Following list
     * (session non-null). Shown while the list is on screen.
     */
    private static void addButton(View row, Object session, String myId, SharedPreferences prefs) {
        if (!(row.getParent() instanceof View)) return;
        View list = (View) row.getParent();
        if (filterPills.containsKey(list)) return;
        View content = list.getRootView().findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout)) return;
        FrameLayout overlay = (FrameLayout) content;

        Context context = list.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        TextView filterPill = pill(context, "Filter: " + FILTERS[filter], density);
        filterPill.setOnClickListener(v -> chooseFilter(filterPill));
        LinearLayout button = new LinearLayout(context);
        button.addView(filterPill);
        if (session != null) {
            TextView checkPill = pill(context, "Check blocks", density);
            checkPill.setOnClickListener(v -> runManually(checkPill, session, myId, prefs));
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gap.setMarginStart(Math.round(8 * density));
            button.addView(checkPill, gap);
        }
        filterPills.put(list, filterPill);
        // Room for the pills' shadows.
        int shadow = Math.round(6 * density);
        button.setPadding(shadow, shadow, shadow, shadow);
        button.setClipToPadding(false);
        button.setVisibility(View.GONE);
        overlay.addView(button, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Follow the list: in a pager the Followers tab shares the screen, so hide when it is swiped away.
        int margin = Math.round(16 * density);
        Rect visible = new Rect();
        int[] origin = new int[2];
        Runnable place = () -> {
            boolean shown = list.isShown() && list.getGlobalVisibleRect(visible) && visible.width() * 2 > list.getWidth();
            button.setVisibility(shown ? View.VISIBLE : View.GONE);
            if (!shown) return;
            overlay.getLocationInWindow(origin);
            button.setX(visible.right - origin[0] - button.getWidth() - margin);
            button.setY(visible.bottom - origin[1] - button.getHeight() - margin);
        };
        ViewTreeObserver.OnGlobalLayoutListener onLayout = place::run;
        ViewTreeObserver.OnScrollChangedListener onScroll = place::run;
        list.getViewTreeObserver().addOnGlobalLayoutListener(onLayout);
        list.getViewTreeObserver().addOnScrollChangedListener(onScroll);
        list.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnGlobalLayoutListener(onLayout);
                v.getViewTreeObserver().removeOnScrollChangedListener(onScroll);
                v.removeOnAttachStateChangeListener(this);
                overlay.removeView(button);
                filterPills.remove(v);
            }
        });
        place.run();
    }

    private static void chooseFilter(TextView filterPill) {
        try {
            new AlertDialog.Builder(filterPill.getContext())
                    .setTitle("Show accounts")
                    .setSingleChoiceItems(FILTERS, filter, (dialog, which) -> {
                        filter = which;
                        dialog.dismiss();
                        // The filter is shared by all follow lists; rebinding their rows applies it.
                        for (Map.Entry<View, TextView> entry : filterPills.entrySet()) {
                            entry.getValue().setText("Filter: " + FILTERS[which]);
                            if (entry.getKey() instanceof AbsListView) ((AbsListView) entry.getKey()).invalidateViews();
                        }
                    })
                    .show();
        } catch (Exception e) {
            Log.e(TAG, "Failed to show filter", e);
        }
    }

    /** Runs a check now, ignoring the interval, and always reports the outcome. */
    private static void runManually(View button, Object session, String myId, SharedPreferences prefs) {
        Context context = button.getContext();
        if (!running.compareAndSet(false, true)) {
            Toast.makeText(context, "A block check is already running", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(context, "Checking your Following list…", Toast.LENGTH_SHORT).show();
        boolean firstRun = !prefs.contains("snapshot_" + myId);
        new Thread(() -> {
            List<String> found = null;
            try {
                found = check(session, myId, prefs);
            } catch (Throwable e) {
                Log.e(TAG, "Manual check failed", e);
            } finally {
                running.set(false);
            }
            List<String> result = found;
            button.post(() -> {
                if (result != null && !result.isEmpty()) showPending(button, prefs, myId);
                else showDialog(button, "Block check", result == null
                        ? "The check could not finish (no connection, or Instagram refused the requests). Nothing was changed; try again later."
                        : firstRun
                        ? "Saved your Following list. The next check compares against it."
                        : "No one disappeared from your Following list since the last check.");
            });
        }, TAG).start();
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
        if (showDialog(row, "Possibly blocked you", "These accounts disappeared from your Following and their "
                + "profiles can no longer be found. They blocked you, or deactivated or deleted their account.\n\n"
                + pending.trim())) {
            prefs.edit().remove("pending_" + myId).apply();
        }
    }

    private static boolean showDialog(View anchor, String title, String message) {
        try {
            new AlertDialog.Builder(anchor.getContext())
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to show dialog", e);
            return false;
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
