package jp.heartlink.common;

import java.util.Map;

public class ApiException extends RuntimeException {
    public final int status;
    public final String code;
    public final Map<String, Object> extra;

    public ApiException(int status, String code, String message, Object... extra) {
        super(message);
        this.status = status;
        this.code = code;
        this.extra = Json.map(extra);
    }

    public static ApiException bad(String message) { return new ApiException(400, "invalid", message); }
    public static ApiException notFound() { return new ApiException(404, "not_found", "内容不存在或已不可见"); }
    public static ApiException forbidden(String message) { return new ApiException(403, "forbidden", message); }
    public static ApiException conflict(String message) { return new ApiException(409, "conflict", message); }

    public static void check(boolean ok, String message) { if (!ok) throw bad(message); }
}
