package com.overload.overload_server.routine;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Component
final class RoutineFileProof {
    private static final byte[] PURPOSE = "overload-routine-memo-origin-v1\0".getBytes(StandardCharsets.UTF_8);
    private final byte[] key;

    RoutineFileProof(@Value("${ROUTINE_SHARE_HMAC_KEY:}") String configuredKey) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(configuredKey);
        } catch (IllegalArgumentException failure) {
            decoded = new byte[0];
        }
        key = decoded;
    }

    String sign(UUID owner, RoutineFile file) {
        if (key.length < 32) throw new RoutineFailure(RoutineFailure.Reason.ROUTINE_MEMO_PROOF_UNAVAILABLE);
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(PURPOSE);
            mac.update(owner.toString().getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(file.withProof(null).bytes()));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Routine memo HMAC unavailable", failure);
        }
    }

    boolean verifies(UUID owner, RoutineFile file) {
        return key.length >= 32 && file.memoProof() != null && MessageDigest.isEqual(
                file.memoProof().getBytes(StandardCharsets.US_ASCII), sign(owner, file).getBytes(StandardCharsets.US_ASCII));
    }

    static String requestHash(RoutineFile file) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.bytes()));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Routine import digest unavailable", failure);
        }
    }
}
