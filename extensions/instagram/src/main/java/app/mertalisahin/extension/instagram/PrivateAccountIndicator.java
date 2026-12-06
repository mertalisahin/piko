package app.mertalisahin.extension.instagram;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

/** Shows a lock after the username of private accounts in followers/following list rows. */
@SuppressWarnings("unused")
public class PrivateAccountIndicator {

    private static int usernameId;
    private static int lockId;

    /** Marker type, so the lock can be told apart from anything else on a recycled row. */
    private static class LockDrawable extends InsetDrawable {
        LockDrawable(Drawable drawable) {
            super(drawable, 0);
        }
    }

    /** Body replaced at patch time with a call to Instagram's User "is_private" getter. */
    private static Boolean isPrivate(Object user) {
        return null;
    }

    // Runs for every row, since recycled rows of public accounts must lose a previous lock.
    public static void onRowBound(View row, Object user) {
        try {
            Context context = row.getContext();
            if (usernameId == 0) {
                usernameId = context.getResources().getIdentifier("follow_list_username", "id", context.getPackageName());
                lockId = context.getResources().getIdentifier("instagram_lock_pano_outline_24", "drawable", context.getPackageName());
            }
            View view = row.findViewById(usernameId);
            if (!(view instanceof TextView) || lockId == 0) return;
            TextView username = (TextView) view;

            // A compound drawable sits outside the text, so ellipsizing a long username keeps it visible.
            Drawable[] drawables = username.getCompoundDrawablesRelative();
            Drawable end = drawables[2] instanceof LockDrawable ? null : drawables[2];
            if (Boolean.TRUE.equals(isPrivate(user))) {
                Drawable icon = context.getDrawable(lockId).mutate();
                icon.setColorFilter(new PorterDuffColorFilter(username.getCurrentTextColor(), PorterDuff.Mode.SRC_IN));
                end = new LockDrawable(icon);
                int size = Math.round(username.getTextSize());
                end.setBounds(0, 0, size, size);
                username.setCompoundDrawablePadding(size / 4);
            }
            if (end != drawables[2]) {
                username.setCompoundDrawablesRelative(drawables[0], drawables[1], end, drawables[3]);
            }
        } catch (Exception e) {
            Log.e("PrivateAccountIndicator", "Failed to bind", e);
        }
    }
}
