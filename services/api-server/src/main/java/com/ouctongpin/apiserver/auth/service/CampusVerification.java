package com.ouctongpin.apiserver.auth.service;

import com.ouctongpin.apiserver.auth.entity.Auth;

/** Both CAS-only accounts and previously bound student numbers qualify. */
public final class CampusVerification {
    private CampusVerification() {}

    // A fixed predicate for queries against auth. No request data is interpolated.
    public static final String SQL = "(verified = 1 OR TRIM(student_no) <> '')";

    public static boolean isVerified(Auth auth) {
        return auth != null && (Boolean.TRUE.equals(auth.getVerified())
                || (auth.getStudentNo() != null && !auth.getStudentNo().isBlank()));
    }
}
