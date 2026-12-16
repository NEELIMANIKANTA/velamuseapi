package com.vela.school;

/** Where a student is in their school. Students are never deleted; they move between these. */
public enum EnrolmentStatus {
    /** Signed up through the school's link and waiting for the school to accept them. */
    WAITING,
    /** Studying now. */
    ACTIVE,
    /** Paused, e.g. a leave of absence. Can sign in, but can't clock in or add hours. */
    ON_HOLD,
    /** Finished the programme. A past student. */
    COMPLETED,
    /** Left or was removed from the school. A past student. */
    WITHDRAWN;

    public boolean past() {
        return this == COMPLETED || this == WITHDRAWN;
    }

    public boolean current() {
        return this == ACTIVE || this == ON_HOLD;
    }
}
