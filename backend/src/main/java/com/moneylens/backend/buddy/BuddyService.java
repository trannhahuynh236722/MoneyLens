package com.moneylens.backend.buddy;

import java.util.ArrayList;
import java.util.List;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class BuddyService {
    private final BuddyProvider provider;
    private final BuddyQuota quota;
    private final boolean enabled;

    public BuddyService(BuddyProvider provider, BuddyQuota quota,
            @Value("${moneylens.buddy.live:false}") boolean enabled) {
        this.provider = provider;
        this.quota = quota;
        this.enabled = enabled;
    }

    public String respond(String subject, BuddyRequest request) {
        BuddyRequest validated = validate(request);
        if ("chat".equals(validated.mode())) {
            var last = validated.messages().get(validated.messages().size() - 1);
            if (!isGeneralQuestion(last.text())) throw new IllegalArgumentException();
            // Older clients may include history. Never forward it to the provider.
            validated = new BuddyRequest("chat", List.of(last), null, validated.maxOutputTokens());
        }
        if (!enabled) throw new BuddyProvider.Failure(503);
        if (!quota.acquire(subject)) throw new BuddyProvider.Failure(429);
        String result = provider.generate(validated);
        if (result == null || result.isBlank()) throw new BuddyProvider.Failure(503);
        String trimmed = result.strip();
        return trimmed.substring(0, Math.min(trimmed.length(), 1500));
    }

    private static boolean isGeneralQuestion(String text) {
        String q = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("[^a-z0-9]+", " ").strip();
        String padded = " " + q + " ";
        for (String privateTerm : List.of(" toi ", " minh ", " cua em ", " tai khoan ", " so du ", " da chi ",
                " giao dich ", " mat khau ", " email ", " vnd ", " dong ", " trieu ", " nghin ", " thu nhap ")) {
            if (padded.contains(privateTerm)) return false;
        }
        if (text.contains("@") || Pattern.compile("\\d").matcher(q.replace("50 30 20", "")).find()) return false;
        return List.of(" la gi ", " nhu the nao ", " cach ", " quy tac ", " vi sao ", " giai thich ",
                " what is ", " how to ").stream().anyMatch(padded::contains);
    }

    static BuddyRequest validate(BuddyRequest request) {
        if (request == null || request.messages() == null || request.maxOutputTokens() == null
                || request.maxOutputTokens() < 1 || request.maxOutputTokens() > 384) {
            throw new IllegalArgumentException();
        }
        boolean chat = "chat".equals(request.mode());
        boolean translate = "translate".equals(request.mode());
        int size = request.messages().size();
        if ((!chat && !translate) || size < 1 || size > 7 || size % 2 == 0
                || (chat && request.targetLanguage() != null)
                || (translate && (size != 1 || !("vi".equals(request.targetLanguage())
                        || "en".equals(request.targetLanguage()))))) {
            throw new IllegalArgumentException();
        }
        List<BuddyRequest.Message> messages = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            var message = request.messages().get(i);
            String role = i % 2 == 0 ? "user" : "assistant";
            int limit = i == size - 1 ? 1000 : 400;
            if (message == null || !role.equals(message.role()) || message.text() == null
                    || message.text().isBlank() || message.text().length() > limit) {
                throw new IllegalArgumentException();
            }
            messages.add(new BuddyRequest.Message(role, message.text().strip()));
        }
        return new BuddyRequest(request.mode(), List.copyOf(messages), request.targetLanguage(),
                request.maxOutputTokens());
    }
}
