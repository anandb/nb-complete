package github.anandb.netbeans.model;

/** One entry in the session dropdown: the session and the title to display for it. */
public record SessionItem(Session session, String title) {

    @Override
    public String toString() {
        String projectName = session.projectName();
        if (projectName != null && !projectName.isEmpty()) {
            return "[" + projectName + "] " + title;
        }
        return title;
    }
}
