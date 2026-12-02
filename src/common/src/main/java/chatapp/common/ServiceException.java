package chatapp.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A failure reported by a service call. Rule violations carry a message the user can read as-is; form
 * checks may also name the fields that failed. Pages that react to a particular failure check its
 * {@link Code}, never the wording of the message.
 */
public final class ServiceException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** What kind of failure this is. */
    public enum Code { RULE, ACCOUNT_LOCKED, NOT_SIGNED_IN, FORBIDDEN, CONNECTION, SERVER }

    private final Code code;
    private final LinkedHashMap<String, String> fieldErrors;

    public ServiceException(String message) {
        this(Code.RULE, message);
    }

    public ServiceException(Code code, String message) {
        super(message);
        this.code = code;
        this.fieldErrors = new LinkedHashMap<>();
    }

    /** One failed form field, e.g. {@code ("email", "This email is already in use.")}. */
    public ServiceException(String field, String message) {
        super(message);
        this.code = Code.RULE;
        this.fieldErrors = new LinkedHashMap<>();
        this.fieldErrors.put(field, message);
    }

    /** Several failed form fields, in form order. The first message is the exception message. */
    public ServiceException(Map<String, String> fieldErrors) {
        super(fieldErrors.values().stream().findFirst().orElse("Check the form and try again."));
        this.code = Code.RULE;
        this.fieldErrors = new LinkedHashMap<>(fieldErrors);
    }

    public Code code() {
        return code;
    }

    /** Field name to message; empty when the error is not tied to a form field. */
    public Map<String, String> fieldErrors() {
        return Collections.unmodifiableMap(fieldErrors);
    }
}
