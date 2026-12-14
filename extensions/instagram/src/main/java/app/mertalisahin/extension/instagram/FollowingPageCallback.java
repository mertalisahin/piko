package app.mertalisahin.extension.instagram;

/**
 * Captures one following-list page. Its superclass is changed at patch time to Instagram's
 * request callback base, and onSuccess is renamed to its success hook, which receives the parsed response.
 */
public class FollowingPageCallback {
    Object response;

    public void onSuccess(Object response) {
        this.response = response;
    }
}
