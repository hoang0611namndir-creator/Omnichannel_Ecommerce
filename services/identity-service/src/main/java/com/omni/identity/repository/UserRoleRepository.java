package com.omni.identity.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Bảng roles / user_roles — đơn giản nên dùng JDBC thay vì mapping JPA nhiều-nhiều. */
@Repository
public class UserRoleRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public UserRoleRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Set<String> findRoleCodes(UUID userId) {
        List<String> codes = jdbc.queryForList("""
                SELECT r.code FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                WHERE ur.user_id = :userId ORDER BY r.id
                """, Map.of("userId", userId), String.class);
        return new LinkedHashSet<>(codes);
    }

    public Map<UUID, Set<String>> findRoleCodes(Collection<UUID> userIds) {
        Map<UUID, Set<String>> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        jdbc.query("""
                SELECT ur.user_id, r.code FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                WHERE ur.user_id IN (:ids) ORDER BY r.id
                """, Map.of("ids", userIds), rs -> {
            result.computeIfAbsent(rs.getObject("user_id", UUID.class), k -> new LinkedHashSet<>())
                    .add(rs.getString("code"));
        });
        return result;
    }

    /** Mã vai trò → id; thiếu mã nào thì map không chứa mã đó. */
    public Map<String, Short> findRoleIds(Collection<String> codes) {
        Map<String, Short> result = new HashMap<>();
        if (codes.isEmpty()) {
            return result;
        }
        jdbc.query("SELECT id, code FROM roles WHERE code IN (:codes)", Map.of("codes", codes),
                rs -> {
                    result.put(rs.getString("code"), rs.getShort("id"));
                });
        return result;
    }

    public void assign(UUID userId, short roleId, UUID assignedBy) {
        jdbc.update("""
                INSERT INTO user_roles (user_id, role_id, assigned_by) VALUES (:userId, :roleId, :assignedBy)
                ON CONFLICT DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("roleId", roleId)
                .addValue("assignedBy", assignedBy));
    }

    public void removeAllExcept(UUID userId, Collection<Short> keepRoleIds) {
        jdbc.update("DELETE FROM user_roles WHERE user_id = :userId AND NOT (role_id = ANY(:keep))",
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("keep", keepRoleIds.toArray(new Short[0])));
    }
}
