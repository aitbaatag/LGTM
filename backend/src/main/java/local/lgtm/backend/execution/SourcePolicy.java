package local.lgtm.backend.execution;

import java.util.regex.Pattern;

/**
 * rustc can read host files while compiling: include_str!("/etc/passwd") embeds a file in the
 * program, and #[path = "..."] or include!(...) echo file contents in error messages.
 * Whatever is read would end up in output that we publish.
 *
 * This check is a first layer only. It matches text, so it can be fooled (for example by
 * passing the macro name through another macro). The real boundary is the container the
 * compiler runs in: non-root, read-only filesystem, no secrets or service-account token on disk.
 */
final class SourcePolicy {

    private static final Pattern INCLUDE = Pattern.compile("\\b(include|include_str|include_bytes)\\b");
    private static final Pattern PATH_ATTRIBUTE = Pattern.compile("#\\s*!?\\s*\\[[^\\]]*\\bpath\\s*=");

    private SourcePolicy() {}

    /** @return a message for the user, or null when the source is acceptable. */
    static String firstViolation(String source) {
        if (INCLUDE.matcher(source).find()) {
            return "The playground does not allow include!, include_str! or include_bytes! "
                    + "(the word \"include\" may not appear in the code). Remove it and run again.\n";
        }
        if (PATH_ATTRIBUTE.matcher(source).find()) {
            return "The playground does not allow the #[path = ...] attribute. Remove it and run again.\n";
        }
        return null;
    }
}
