package com.omni.identity.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * one_time_tokens: token dùng một lần (đặt lại mật khẩu). DB chỉ lưu SHA-256 của token, không lưu dạng rõ.
 */
@Repository
public class OneTimeTokenRepository {

    public static final String RESET_PASSWORD = "RESET_PASSWORD";

    public record OneTimeToken(UUID id, UUID userId, Instant expiresAt, Instant usedAt) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public OneTimeTokenRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID userId, String type, String tokenHash, Instant expiresAt) {
        jdbc.update("""
                INSERT INTO one_time_tokens (user_id, type, token_hash, expires_at)
                VALUES (:userId, :type, :hash, :expiresAt)
                """, new MapSqlParameterSource()
                .addValue("userId", userId).addValue("type", type).addValue("hash", tokenHash)
                .addValue("expiresAt", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC)));
    }

    /** Vô hiệu các token cũ chưa dùng (chỉ link mới nhất có hiệu lực). */
    public int invalidateUnused(UUID userId, String type) {
        return jdbc.update("""
                UPDATE one_time_tokens SET used_at = now()
                WHERE user_id = :userId AND type = :type AND used_at IS NULL
                """, Map.of("userId", userId, "type", type));
    }

    /** Khóa dòng token: 2 request dùng cùng token song song thì chỉ 1 cái thành công. */
    public Optional<OneTimeToken> lockByHash(String tokenHash, String type) {
        return jdbc.query("""
                SELECT id, user_id, expires_at, used_at FROM one_time_tokens
                WHERE token_hash = :hash AND type = :type FOR UPDATE
                """, Map.of("hash", tokenHash, "type", type), (rs, i) -> new OneTimeToken(
                rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant(),
                rs.getObject("used_at", OffsetDateTime.class) == null ? null
                        : rs.getObject("used_at", OffsetDateTime.class).toInstant()))
                .stream().findFirst();
    }

    public void markUsed(UUID id) {
        jdbc.update("UPDATE one_time_tokens SET used_at = now() WHERE id = :id", Map.of("id", id));
    }
}
