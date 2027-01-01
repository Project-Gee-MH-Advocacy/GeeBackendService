import java.util.Map;

/** The same GitHub identity must own the build, archive and promotion. */
final class ReleaseSource {
    static final String REPO = "Project-Gee-MH-Advocacy/GeeBackendService";
    static final long ID = 1520090859L;
    static final long OWNER_ID = 375974457L;
    static final String BUILD = "local-development.yml";
    static final String PROMOTION = "verify-package.yml";
    static final String WORKFLOWS = ".github/workflows/";

    private ReleaseSource() {}

    private static boolean id(Object value, long expected) {
        return (value instanceof Integer || value instanceof Long) && ((Number)value).longValue() == expected;
    }

    static boolean matches(Map<?,?> repo) {
        return REPO.equals(repo.get("full_name")) && id(repo.get("id"), ID)
                && repo.get("owner") instanceof Map<?,?> owner && id(owner.get("id"), OWNER_ID);
    }

    static boolean privateRun(Map<?,?> run) {
        return run.get("repository") instanceof Map<?,?> repo && matches(repo)
                && Boolean.TRUE.equals(repo.get("private"))
                && run.get("head_repository") instanceof Map<?,?> head && id(head.get("id"), ID);
    }
}
