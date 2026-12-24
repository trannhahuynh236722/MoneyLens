package com.moneylens.backend.config;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Automatically loads DPAPI-encrypted local AI secrets into System Properties at application launch
 * if running on Windows and no environment variables were passed.
 * Enables zero-configuration IDE "Run" button usage for local AI development.
 */
public final class DpapiSecretAutoLoader {

    private static final Logger log = LoggerFactory.getLogger(DpapiSecretAutoLoader.class);

    private DpapiSecretAutoLoader() {}

    public static void loadIfMissing() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (!os.contains("win")) {
            return;
        }

        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null || localAppData.isBlank()) {
            return;
        }

        boolean smartSnapNeeded = System.getenv("MONEYLENS_GEMINI_API_KEY") == null
                && System.getProperty("moneylens.smartsnap.hybrid.api-key") == null;
        boolean buddyNeeded = System.getenv("BUDDY_GEMINI_API_KEY") == null
                && System.getProperty("moneylens.buddy.api-key") == null;

        if (!smartSnapNeeded && !buddyNeeded) {
            return;
        }

        File geminiDpapiFile = new File(localAppData, "MoneyLens\\gemini-api-key.dpapi");
        File buddyDpapiFile = new File(localAppData, "MoneyLens\\buddy-gemini-api-key.dpapi");

        if (smartSnapNeeded && geminiDpapiFile.exists()) {
            String secret = decryptDpapiFile(geminiDpapiFile.getAbsolutePath());
            if (secret != null && !secret.isBlank()) {
                System.setProperty("moneylens.smartsnap.hybrid.api-key", secret);
                log.info("SmartSnap Gemini API Key automatically loaded from local DPAPI storage for IDE session.");
            }
        }

        if (buddyNeeded) {
            File fileToUse = buddyDpapiFile.exists() ? buddyDpapiFile : geminiDpapiFile;
            if (fileToUse.exists()) {
                String secret = decryptDpapiFile(fileToUse.getAbsolutePath());
                if (secret != null && !secret.isBlank()) {
                    System.setProperty("moneylens.buddy.api-key", secret);
                    System.setProperty("moneylens.buddy.live", "true");
                    log.info("Buddy AI Gemini API Key automatically loaded from local DPAPI storage for IDE session.");
                }
            }
        }
    }

    private static String decryptDpapiFile(String filePath) {
        try {
            String script = "$f = '" + filePath.replace("'", "''") + "'; "
                    + "if (Test-Path $f) { "
                    + "$sec = ConvertTo-SecureString (Get-Content $f); "
                    + "$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec); "
                    + "try { [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr) } "
                    + "finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr); $sec.Dispose() } "
                    + "}";

            ProcessBuilder pb = new ProcessBuilder(
                    "powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script
            );
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            try (InputStream in = proc.getInputStream()) {
                String output = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                proc.waitFor();
                if (proc.exitValue() == 0 && !output.isBlank()) {
                    return output;
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to decrypt local DPAPI secret file: {}", ex.getMessage());
        }
        return null;
    }
}
