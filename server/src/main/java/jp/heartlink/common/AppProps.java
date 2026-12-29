package jp.heartlink.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app")
public record AppProps(String env, int adminPort, String baseUrl, String adminUrl, String secret, String storageDir, String webDir, String adminDir,
                       boolean jobs, int rateLimit, String mailFrom, Sms sms, Push push, Pay pay, Seo seo) {
    public record Sms(String provider, String twilioSid, String twilioToken, String twilioFrom) {}
    public record Push(String publicKey, String privateKey, String subject) {}
    public record Pay(String provider, String stripeSecret, String stripePublishable, String stripeWebhookSecret, String stripeProduct) {}

    public record Seo(String index, String google, String bing, String baidu, String indexnow) {}

    /** 域名末尾多写的斜杠会让拼出来的链接和 WebSocket 的来源检查出错，这里统一去掉。 */
    public AppProps {
        baseUrl = baseUrl == null ? null : baseUrl.replaceAll("/+$", "");
        adminUrl = adminUrl == null ? null : adminUrl.replaceAll("/+$", "");
    }

    public boolean prod() { return "prod".equals(env); }
    public boolean https() { return baseUrl.startsWith("https://"); }
}
