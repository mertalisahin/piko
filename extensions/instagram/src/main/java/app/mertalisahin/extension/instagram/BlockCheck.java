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
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.WrapperListAdapter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final int MAX_HISTORY = 100;
    private static final String USER_SESSION = "com.instagram.common.session.UserSession";
    private static final String FOLLOW_LIST_DATA = "com.instagram.follow.analytics.FollowListData";

    private static final AtomicBoolean running = new AtomicBoolean();
    private static String[] names;
    private static Field sessionField, listTypeField, configField, dataField;
    private static boolean unresolvable;
    private static final Object[] NOT_OWN = {};
    // Per row binder (one per list): {session, myId} if it is the own Following list, else NOT_OWN.
    private static final Map<Object, Object[]> binderInfo = new WeakHashMap<>();
    private static final Map<String, Method> methodCache = new ConcurrentHashMap<>();
    private static Class<?> rowBinderClass;
    // Each follow list on screen (e.g. both tabs of a pager) and the Filter button floating over it.
    private static final Map<View, TextView> filterPills = new WeakHashMap<>();
    // Not persisted: a filter silently left on after a restart would look like missing accounts.
    private static final String[] FILTERS = {"All", "Private", "Public", "Verified"};
    private static int filter;

    /** Replaced at patch time with Instagram's obfuscated names, one per line (see FollowingListToolsPatch). */
    private static String names() {
        return "";
    }

    private static String name(int index) {
        if (names == null) names = names().split("\n");
        return names[index];
    }

    // Called after Instagram binds a row of any followers/following list. Adds the floating buttons,
    // and runs the block check for the logged-in user's own Following list.
    public static void onRowBound(Object binder, int position, View row, Object user) {
        try {
            Object[] own = ownFollowing(binder);
            boolean hasButton = row.getParent() != null && filterPills.containsKey(row.getParent());
            if (own == NOT_OWN) {
                // A new row isn't attached yet, so the list it belongs to is only known after this.
                if (!hasButton) row.post(() -> addButton(row, null, null, null));
                return;
            }
            Object session = own[0];
            String myId = (String) own[1];
            SharedPreferences prefs = row.getContext().getSharedPreferences("mertalisahin_block_check", Context.MODE_PRIVATE);
            showPending(row, prefs, myId);
            if (!hasButton) row.post(() -> addButton(row, session, myId, prefs));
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

    /** {session, myId} if this binder shows the logged-in user's own Following list, else NOT_OWN. Cached per binder. */
    private static Object[] ownFollowing(Object binder) throws Exception {
        Object[] info = binderInfo.get(binder);
        if (info != null) return info;
        if (unresolvable) return NOT_OWN;
        if (sessionField == null && !resolveFields(binder.getClass())) {
            unresolvable = true;
            Log.e(TAG, "Follow list binder layout not recognised");
            return NOT_OWN;
        }
        info = NOT_OWN;
        Object listType = listTypeField.get(binder);
        if (listType instanceof Enum && "FOLLOWING".equals(((Enum<?>) listType).name())) {
            Object session = sessionField.get(binder);
            Object config = configField.get(binder);
            Object data = config == null ? null : dataField.get(config);
            // Not set up yet: decide on a later row instead of caching a wrong answer.
            if (session == null || data == null) return NOT_OWN;
            String myId = (String) session.getClass().getMethod("getUserId").invoke(session);
            // FollowListData holds the id of the profile whose list this is among its String fields.
            for (Field f : data.getClass().getDeclaredFields()) {
                if (f.getType() != String.class) continue;
                f.setAccessible(true);
                if (myId.equals(f.get(data))) info = new Object[]{session, myId};
            }
        }
        binderInfo.put(binder, info);
        return info;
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
        editor.putString("history_" + myId, addHistory(prefs.getString("history_" + myId, null), saved == null,
                following.size(), found));
        editor.apply();
        return found;
    }

    /** Appends one finished check to the stored history, keeping the newest MAX_HISTORY. */
    private static String addHistory(String stored, boolean firstRun, int following, List<String> found) throws Exception {
        JSONArray history = stored == null ? new JSONArray() : new JSONArray(stored);
        history.put(new JSONObject()
                .put("time", System.currentTimeMillis())
                .put("first", firstRun)
                .put("following", following)
                .put("found", new JSONArray(found)));
        JSONArray kept = new JSONArray();
        for (int i = Math.max(0, history.length() - MAX_HISTORY); i < history.length(); i++) kept.put(history.get(i));
        return kept.toString();
    }

    private static void showHistory(View anchor, SharedPreferences prefs, String myId) {
        StringBuilder text = new StringBuilder();
        try {
            JSONArray history = new JSONArray(prefs.getString("history_" + myId, "[]"));
            DateFormat format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
            for (int i = history.length() - 1; i >= 0; i--) {
                JSONObject entry = history.getJSONObject(i);
                JSONArray found = entry.getJSONArray("found");
                text.append(format.format(new Date(entry.getLong("time")))).append('\n');
                if (entry.optBoolean("first")) {
                    text.append("First check, saved ").append(entry.getInt("following")).append(" accounts");
                } else if (found.length() == 0) {
                    text.append("No changes (").append(entry.getInt("following")).append(" following)");
                } else {
                    text.append(found.length()).append(" possibly blocked you:");
                    for (int j = 0; j < found.length(); j++) text.append(' ').append(found.getString(j));
                }
                text.append("\n\n");
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to read history", e);
        }
        showDialog(anchor, "Block check history",
                text.length() == 0 ? "No check has finished yet." : text.toString().trim(), null);
    }

    private static boolean matchesFilter(Object user) {
        if (filter == 0) return true;
        try {
            if (filter == 3) return Boolean.TRUE.equals(Model.value(user, Model.IS_VERIFIED));
            return (filter == 1) == Boolean.TRUE.equals(Model.value(user, Model.IS_PRIVATE));
        } catch (Exception e) {
            Log.e(TAG, "Failed to read row user", e);
            return true;
        }
    }

    /** Called by Instagram's list adapters for every row they add; true leaves the row out. */
    public static boolean skipRow(Object binder, Object model) {
        if (filter == 0 || binder == null) return false;
        try {
            if (rowBinderClass == null) rowBinderClass = Class.forName(name(8));
            return binder.getClass() == rowBinderClass && !matchesFilter(model);
        } catch (Exception e) {
            Log.e(TAG, "Failed to filter row", e);
            return false;
        }
    }

    /** Rebuilds a list's rows through its adapter's own rebuild method, which re-applies the filter. */
    private static void refreshList(View list) {
        if (!(list instanceof AbsListView)) return;
        Object adapter = ((AbsListView) list).getAdapter();
        if (adapter instanceof WrapperListAdapter) adapter = ((WrapperListAdapter) adapter).getWrappedAdapter();
        if (adapter == null) return;
        try {
            for (String entry : name(9).split(";")) {
                String[] parts = entry.split("\\|");
                if (parts.length != 3 || !parts[0].equals(adapter.getClass().getName())) continue;
                for (Method m : adapter.getClass().getDeclaredMethods()) {
                    Class<?>[] types = m.getParameterTypes();
                    if (!m.getName().equals(parts[1]) || types.length != Integer.parseInt(parts[2])) continue;
                    Object[] args = new Object[types.length];
                    for (int i = 0; i < types.length; i++) {
                        if (types[i] == boolean.class) args[i] = false;
                        else if (types[i] == int.class) args[i] = 0;
                        else if (types[i].isInstance(adapter)) args[i] = adapter;
                    }
                    m.setAccessible(true);
                    m.invoke(Modifier.isStatic(m.getModifiers()) ? null : adapter, args);
                    return;
                }
            }
            Log.e(TAG, "No rebuild method for " + adapter.getClass().getName());
            if (adapter instanceof BaseAdapter) ((BaseAdapter) adapter).notifyDataSetChanged();
        } catch (Exception e) {
            Log.e(TAG, "Failed to refresh list", e);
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
            checkPill.setOnLongClickListener(v -> {
                showHistory(checkPill, prefs, myId);
                return true;
            });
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
                        // The filter is shared by all follow lists on screen.
                        for (Map.Entry<View, TextView> entry : new ArrayList<>(filterPills.entrySet())) {
                            entry.getValue().setText("Filter: " + FILTERS[which]);
                            refreshList(entry.getKey());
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
                        : "No one disappeared from your Following list since the last check.",
                        () -> showHistory(button, prefs, myId));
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
                Object id = Model.value(user, Model.ID);
                if (id != null) following.put(id.toString(), (String) Model.value(user, Model.USERNAME));
            }
            String next = (String) invoke(callback.response, name(5));
            if (next == null || next.isEmpty() || next.equals(maxId)) return following;
            maxId = next;
        }
        return null;
    }

    /** The profile, or null when Instagram answers with an error such as "User not found". Throws on network failure. */
    private static Object fetchUser(Object session, String id) throws Exception {
        Class<?> repository = Class.forName(name(6));
        for (Field f : repository.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) && f.getType() == repository) {
                f.setAccessible(true);
                return invoke(f.get(null), name(7), session, id);
            }
        }
        throw new IllegalStateException("Profile repository instance not found");
    }

    private static void showPending(View row, SharedPreferences prefs, String myId) {
        String pending = prefs.getString("pending_" + myId, null);
        if (pending == null || !row.isAttachedToWindow()) return;
        if (showDialog(row, "Possibly blocked you", "These accounts disappeared from your Following and their "
                + "profiles can no longer be found. They blocked you, or deactivated or deleted their account.\n\n"
                + pending.trim(), () -> showHistory(row, prefs, myId))) {
            prefs.edit().remove("pending_" + myId).apply();
        }
    }

    /** Shows a dialog; a non-null history adds a History button that opens it. */
    private static boolean showDialog(View anchor, String title, String message, Runnable history) {
        try {
            AlertDialog.Builder builder = new AlertDialog.Builder(anchor.getContext())
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null);
            if (history != null) builder.setNeutralButton("History", (dialog, which) -> history.run());
            builder.show();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to show dialog", e);
            return false;
        }
    }

    /** Calls a method by name and the types of its arguments; a Class target means a static call. */
    private static Object invoke(Object target, String methodName, Object... args) throws Exception {
        Class<?> type = target instanceof Class ? (Class<?>) target : target.getClass();
        // Cached: User alone has hundreds of methods, and the filter calls this for every row.
        String key = type.getName() + '#' + methodName + '#' + args.length;
        Method method = methodCache.get(key);
        if (method == null || !accepts(method.getParameterTypes(), args)) {
            method = findMethod(type, methodName, args);
            methodCache.put(key, method);
        }
        try {
            return method.invoke(target instanceof Class ? null : target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
    }

    private static Method findMethod(Class<?> type, String methodName, Object[] args) throws NoSuchMethodException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodName) || !accepts(m.getParameterTypes(), args)) continue;
                m.setAccessible(true);
                return m;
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
