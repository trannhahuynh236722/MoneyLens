package com.moneylens.backend.smartsnap.credit;

public enum SmartSnapRequestStatus {
    RESERVED,
    SUCCEEDED,
    FAILED,
    EXPIRED,
    UNKNOWN_OUTCOME;

    public boolean isTerminal() {
        return this != RESERVED;
    }
}
