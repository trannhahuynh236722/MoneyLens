package com.moneylens.backend.buddy;

import java.util.List;

public record BuddyRequest(String mode, List<Message> messages, String targetLanguage, Integer maxOutputTokens) {
    public record Message(String role, String text) {}
}
