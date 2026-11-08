package com.omni.common.web;

import org.slf4j.MDC;

/** Truy cập correlationId của request/message hiện tại (lưu trong MDC để log tự in ra). */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private CorrelationId() {
    }

    public static String current() {
        return MDC.get(MDC_KEY);
    }

    public static void set(String correlationId) {
        if (correlationId == null) {
            MDC.remove(MDC_KEY);
        } else {
            MDC.put(MDC_KEY, correlationId);
        }
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    /** Chỉ nhận giá trị ngắn, ký tự an toàn — tránh log injection từ header của client. */
    public static boolean isValid(String value) {
        return value != null && value.length() <= 64 && value.matches("[A-Za-z0-9._-]+");
    }
}
