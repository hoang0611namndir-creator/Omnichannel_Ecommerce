package com.omni.identity.util;

import jakarta.servlet.http.HttpServletRequest;

/** IP + User-Agent của client (Gateway gắn X-Forwarded-For). */
public record ClientInfo(String ipAddress, String userAgent) {

    public static ClientInfo from(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank()
                ? forwarded.split(",")[0].trim()
                : request.getRemoteAddr();
        return new ClientInfo(truncate(ip, 45), truncate(request.getHeader("User-Agent"), 255));
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
