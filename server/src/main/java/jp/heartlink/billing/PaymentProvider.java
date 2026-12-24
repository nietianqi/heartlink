package jp.heartlink.billing;

import java.time.LocalDateTime;

/** 支付服务商。卡号只在服务商页面输入，本系统只保存令牌和卡号后 4 位。 */
public interface PaymentProvider {
    record Setup(String id, String url) {}
    record Card(String customerId, String methodId, String brand, String last4) {}
    /** status：paid 已付、action 需要本人验证（3D Secure）、failed 失败、none 还没有结果。 */
    record Result(String status, String paymentId, String subscriptionId, String clientSecret, String failure) {
        static Result paid(String payment, String sub) { return new Result("paid", payment, sub, null, null); }
        static Result failed(String why) { return new Result("failed", null, null, null, why); }
    }
    /** 服务商通知：kind 为 paid、failed、canceled。 */
    record Notice(String id, String type, String kind, String orderNo, String subscriptionId, String paymentId, int amount, String failure, LocalDateTime periodEnd) {}

    String name();
    Setup startSetup(long userId, String customerId, String returnUrl);
    /** 还没有完成时返回 null。 */
    Card finishSetup(String setupId);
    Result subscribe(Card card, String plan, int price, String orderNo);
    Result payOnce(Card card, int amount, String title, String orderNo);
    /** 本人验证后再查一次结果。 */
    Result check(String paymentId, String subscriptionId);
    /** 从下一期开始按新价格扣款，本期差价由 payOnce 收取。 */
    void changePrice(String subscriptionId, String plan, int price);
    void setAutoRenew(String subscriptionId, boolean on);
    void cancelNow(String subscriptionId);
    /** 红娘服务暂停期间停止扣款；恢复时从 nextCharge 起继续按月扣款。 */
    void pause(String subscriptionId);
    void unpause(String subscriptionId, LocalDateTime nextCharge);
    /** 更换付款方式后，重试没有扣成功的一期。 */
    Result retry(String subscriptionId, Card card, int amount, String orderNo);
    /** 服务商自动续费时，查询这一期的扣款结果；none 表示还没有。 */
    Result renewal(String subscriptionId, LocalDateTime periodEnd);
    /** true：由服务商按期扣款；false：由本系统的定时任务扣款。 */
    boolean autoCharges();
    String refund(String paymentId, int amount, String key);
}
