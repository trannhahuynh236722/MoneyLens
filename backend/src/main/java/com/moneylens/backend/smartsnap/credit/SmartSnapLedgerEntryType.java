package com.moneylens.backend.smartsnap.credit;

public enum SmartSnapLedgerEntryType {
    GRANT(10),
    RESERVE(-1),
    COMMIT(0),
    RELEASE(1);

    private final int expectedDelta;

    SmartSnapLedgerEntryType(int expectedDelta) {
        this.expectedDelta = expectedDelta;
    }

    public int expectedDelta() {
        return expectedDelta;
    }
}
