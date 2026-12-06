package app.mertalisahin.extension.instagram;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

/** Appends a lock to the username of private accounts in followers/following list rows. */
@SuppressWarnings("unused")
public class PrivateAccountIndicator {

    private static int usernameId;
    private static int lockId;

    /** Marker type, so a row Instagram didn't rebind isn't given a second lock. */
    private static class LockSpan extends ImageSpan {
        LockSpan(Drawable drawable) {
            super(drawable, ImageSpan.ALIGN_BASELINE);
        }
    }

    /** Body replaced at patch time with a call to Instagram's User "is_private" getter. */
    private static Boolean isPrivate(Object user) {
        return null;
    }

    public static void onRowBound(View row, Object user) {
        try {
            if (!Boolean.TRUE.equals(isPrivate(user))) return;

            Context context = row.getContext();
            if (usernameId == 0) {
                usernameId = context.getResources().getIdentifier("follow_list_username", "id", context.getPackageName());
                lockId = context.getResources().getIdentifier("instagram_lock_pano_outline_24", "drawable", context.getPackageName());
            }
            View view = row.findViewById(usernameId);
            if (!(view instanceof TextView) || lockId == 0) return;
            TextView username = (TextView) view;

            CharSequence text = username.getText();
            if (text instanceof Spanned
                    && ((Spanned) text).getSpans(0, text.length(), LockSpan.class).length > 0) return;

            Drawable lock = context.getDrawable(lockId).mutate();
            int size = Math.round(username.getTextSize());
            lock.setBounds(0, 0, size, size);
            lock.setColorFilter(new PorterDuffColorFilter(username.getCurrentTextColor(), PorterDuff.Mode.SRC_IN));

            SpannableStringBuilder withLock = new SpannableStringBuilder(text).append(' ');
            int start = withLock.length();
            withLock.append('￼')
                    .setSpan(new LockSpan(lock), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            username.setText(withLock);
        } catch (Exception e) {
            Log.e("PrivateAccountIndicator", "Failed to bind", e);
        }
    }
}
