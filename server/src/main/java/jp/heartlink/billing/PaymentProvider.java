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

    Result NONE = new Result("none", null, null, null, null);

    String name();
    Setup startSetup(long userId, String customerId, String returnUrl);
    /** 还没有完成时返回 null。 */
    Card finishSetup(String setupId);
    /** 每 months 个月扣款一次。 */
    Result subscribe(Card card, String plan, int months, int price, String orderNo);
    Result payOnce(Card card, int amount, String title, String orderNo);
    /** 本人验证后再查一次结果。 */
    Result check(String paymentId, String subscriptionId);
    /** 付款请求没有得到回复时，按订单号查询到底有没有付款；none 表示没有找到。 */
    Result find(Card card, boolean subscription, String orderNo);
    /** 一个订阅在本系统里应有的样子。plan、months、price 从下一期开始生效；periodEnd 是下次扣款时间。 */
    record Target(String subscriptionId, String methodId, String plan, int months, int price, boolean renew, boolean ended, boolean paused, LocalDateTime periodEnd) {}
    /** 把服务商那边的订阅调成和 Target 一致。可以重复调用；失败时抛 ApiException，由 Billing 稍后重试。 */
    void sync(Target t);
    /** 取消还没有在本系统开通的订阅（本人验证没有完成）。 */
    void cancelNow(String subscriptionId);
    /** 更换付款方式后，重试没有扣成功的一期。 */
    Result retry(String subscriptionId, Card card, int amount, String orderNo);
    /** 服务商自动续费时，查询这一期的扣款结果；none 表示还没有，canceled 表示订阅在服务商那边已经取消。 */
    Result renewal(String subscriptionId, LocalDateTime periodEnd);
    /** true：由服务商按期扣款；false：由本系统的定时任务扣款。 */
    boolean autoCharges();
    String refund(String paymentId, int amount, String key);
}
