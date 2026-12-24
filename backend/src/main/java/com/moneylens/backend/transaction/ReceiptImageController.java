package com.moneylens.backend.transaction;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Private receipt media. Transaction ownership is checked on every access. */
@RestController
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "moneylens.receipts.enabled", havingValue = "true")
@RequestMapping("/api/transactions/{id}/receipt-image")
public class ReceiptImageController {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final TransactionService transactions;
    private final Path root;

    public ReceiptImageController(TransactionService transactions,
            @Value("${moneylens.receipts.storage:./private-receipts}") String storage) {
        this.transactions = transactions;
        this.root = Path.of(storage).toAbsolutePath().normalize();
    }

    private Path ownedPath(Jwt jwt, long id) {
        var tx = transactions.findByIdForSubject(jwt.getSubject(), id);
        if (!"RECEIPT_SCAN".equals(tx.sourceType())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        long userId = TransactionService.resolveUserId(jwt.getSubject());
        return root.resolve(Long.toString(userId)).resolve(id + ".jpg");
    }

    @PutMapping(consumes = MediaType.IMAGE_JPEG_VALUE)
    public synchronized ResponseEntity<Void> put(@AuthenticationPrincipal Jwt jwt,
            @PathVariable long id, @RequestBody byte[] bytes) throws Exception {
        Path target = ownedPath(jwt, id);
        if (bytes.length < 4 || bytes.length > MAX_BYTES || (bytes[0] & 255) != 255 || (bytes[1] & 255) != 216) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid receipt JPEG");
        }
        // Inspect dimensions before decoding untrusted image data.
        try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReadersByFormatName("jpeg");
            if (!readers.hasNext()) throw new IOException("JPEG reader unavailable");
            var reader = readers.next();
            try {
                reader.setInput(stream);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > 25_000_000L)
                    throw new IOException("Invalid image dimensions");
                reader.read(0);
            } finally { reader.dispose(); }
        } catch (IOException | RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid receipt JPEG");
        }
        try {
            Files.createDirectories(target.getParent());
            if (Files.exists(target)) {
                if (!MessageDigest.isEqual(Files.readAllBytes(target), bytes))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Receipt image already exists");
                return ResponseEntity.noContent().build();
            }
            Path temp = Files.createTempFile(target.getParent(), "receipt-", ".tmp");
            try {
                Files.write(temp, bytes);
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temp); }
            return ResponseEntity.noContent().build();
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Receipt storage unavailable");
        }
    }

    @GetMapping(produces = MediaType.IMAGE_JPEG_VALUE)
    public ResponseEntity<byte[]> get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) throws IOException {
        Path target = ownedPath(jwt, id);
        if (!Files.isRegularFile(target)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.IMAGE_JPEG).body(Files.readAllBytes(target));
    }
}
