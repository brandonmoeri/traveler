package com.traveler.mes.testing;

import com.traveler.mes.audit.AuditService;
import com.traveler.mes.auth.User;
import com.traveler.mes.common.ApiException;
import com.traveler.mes.common.Nulls;
import com.traveler.mes.reference.ReferenceDataService;
import com.traveler.mes.reference.Station;
import com.traveler.mes.reference.StationKind;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-station API keys for test equipment. Keys are 256-bit random values, so a fast SHA-256 hash is
 * sufficient (no password stretching needed). Rotation issues a new key and, by default, revokes the old.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ApiKeyService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StationApiKeyRepository keys;
    private final ReferenceDataService reference;
    private final AuditService audit;
    private final Clock clock;

    public record IssuedKey(Long id, String stationCode, String key, String keyPrefix, Instant createdAt) {}

    public record KeyView(Long id, String stationCode, String keyPrefix, String createdBy, Instant createdAt,
                          String revokedBy, Instant revokedAt, boolean active) {}

    public IssuedKey issue(Long stationId, boolean revokeExisting, User actor) {
        Station station = reference.station(stationId);
        if (station.getKind() != StationKind.TEST) {
            throw ApiException.invalid("STATION_NOT_TEST", station.getCode() + " is not a test station.");
        }
        if (revokeExisting) {
            keys.findByStationIdAndRevokedAtIsNull(stationId).forEach(k -> revoke(k, actor));
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String key = "tsk_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        StationApiKey k = new StationApiKey();
        k.setStation(station);
        k.setKeyPrefix(key.substring(0, 12));
        k.setKeyHash(hash(key));
        k.setCreatedBy(actor);
        k.setCreatedAt(Instant.now(clock));
        keys.save(k);
        audit.record(actor, "station_api_key", k.getId(), "issued",
                Map.of("station", station.getCode(), "prefix", k.getKeyPrefix()));
        return new IssuedKey(k.getId(), station.getCode(), key, k.getKeyPrefix(), k.getCreatedAt());
    }

    public KeyView revoke(Long keyId, User actor) {
        StationApiKey k = Nulls.find(keys, keyId, () -> ApiException.notFound("API_KEY_NOT_FOUND", "API key " + keyId + " not found."));
        if (k.getRevokedAt() == null) revoke(k, actor);
        return view(k);
    }

    @Transactional(readOnly = true)
    public List<KeyView> list(Long stationId) {
        reference.station(stationId);
        return keys.findByStationIdOrderByIdDesc(stationId).stream().map(ApiKeyService::view).toList();
    }

    /** The station a presented key belongs to, or 401. */
    @Transactional(readOnly = true)
    public Station authenticate(String presented) {
        if (presented == null || presented.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY", "Missing X-Api-Key header.");
        }
        return keys.findActiveByHash(hash(presented.trim()))
                .map(k -> k.getStation())
                .filter(st -> st.isActive())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_API_KEY",
                        "Unknown or revoked API key."));
    }

    private void revoke(StationApiKey k, User actor) {
        k.setRevokedAt(Instant.now(clock));
        k.setRevokedBy(actor);
        audit.record(actor, "station_api_key", k.getId(), "revoked", Map.of("prefix", k.getKeyPrefix()));
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyView view(StationApiKey k) {
        return new KeyView(k.getId(), k.getStation().getCode(), k.getKeyPrefix(), k.getCreatedBy().getUsername(),
                k.getCreatedAt(), k.getRevokedBy() == null ? null : k.getRevokedBy().getUsername(), k.getRevokedAt(),
                k.getRevokedAt() == null);
    }
}
