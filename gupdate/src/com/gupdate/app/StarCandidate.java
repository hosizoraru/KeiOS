package com.gupdate.app;

/** One repository row in the Star List importer. */
final class StarCandidate {

    static final int Q_ANDROID = 0;
    static final int Q_REVIEW = 1;
    static final int Q_OTHER = 2;
    static final int Q_ARCHIVED = 3;

    String owner = "";
    String repo = "";
    String description = "";
    String language = "";
    int stars = 0;
    int quality = Q_REVIEW;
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
            case Q_ANDROID: return "Android/APK";
            case Q_OTHER: return "其他平台";
            case Q_ARCHIVED: return "归档/Fork";
            default: return "待确认";
        }
    }
}
