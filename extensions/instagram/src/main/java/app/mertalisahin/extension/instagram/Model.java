package app.mertalisahin.extension.instagram;

/** Reads fields of Instagram's generated User model, which looks each field up by its name's hash. */
public final class Model {
    static final int ID = "id".hashCode();
    static final int USERNAME = "username".hashCode();
    static final int IS_PRIVATE = "is_private".hashCode();
    static final int IS_VERIFIED = "is_verified".hashCode();

    /** Body replaced at patch time with a call to the model's field accessor. */
    static Object value(Object model, int keyHash) {
        return null;
    }
}
