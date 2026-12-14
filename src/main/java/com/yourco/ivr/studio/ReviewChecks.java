package com.yourco.ivr.studio;

final class ReviewChecks {
    private ReviewChecks() {}

    static void check(boolean ok, String msg) {
        if (!ok) throw new IllegalArgumentException(msg);
    }

    static boolean text(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
