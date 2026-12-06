package app.mertalisahin.extension.instagram;

/**
 * Captures one following-list page. Its superclass is changed at patch time to Instagram's
 * request callback base, whose A0C(Object) receives the parsed response on success.
 */
public class FollowingPageCallback {
    Object response;

    public void A0C(Object response) {
        this.response = response;
    }
}
