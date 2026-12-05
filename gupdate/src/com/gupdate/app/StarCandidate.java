package com.gupdate.app;

/** One repository row in the Star List importer. */
final class StarCandidate {

    static final int Q_APP = 0;
    static final int Q_MAYBE = 1;
    static final int Q_OTHER = 2;
    static final int Q_ARCHIVED = 3;

    String owner = "";
    String repo = "";
    String description = "";
    String language = "";
    /** Repository topics, the strongest signal GitHub gives us for free. */
    final java.util.List<String> topics = new java.util.ArrayList<>();
    /** Why this row landed in its bucket — shown under every title. */
    String reason = "";
    /** True when the row came from a Star List HTML page, which carries no metadata. */
    boolean fromList = false;
    int stars = 0;
    int quality = Q_MAYBE;
    boolean archived = false;
    boolean fork = false;
    boolean tracked = false;
    boolean selected = false;
    boolean verified = false;
    boolean verifying = false;
    String pkg = "";
    String error = "";

    String fullName() {
        return owner + "/" + repo;
    }

    String qualityLabel() {
        switch (quality) {
            case Q_APP: return "Android App";
            case Q_OTHER: return "非 App";
            case Q_ARCHIVED: return "归档/Fork";
            default: return "待确认";
        }
    }
}
