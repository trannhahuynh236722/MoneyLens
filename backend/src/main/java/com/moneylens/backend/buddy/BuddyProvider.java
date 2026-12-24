package com.moneylens.backend.buddy;

public interface BuddyProvider {
    String generate(BuddyRequest request);

    final class Failure extends RuntimeException {
        private final int status;
        public Failure(int status) {
            super("Buddy provider unavailable");
            this.status = status;
        }
        public int status() { return status; }
    }
}
