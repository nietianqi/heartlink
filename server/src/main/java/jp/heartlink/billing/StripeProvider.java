package jp.heartlink.billing;

import com.stripe.Stripe;
import com.stripe.exception.CardException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.Customer;
import com.stripe.model.Event;
import com.stripe.model.Invoice;
import com.stripe.model.InvoicePayment;
import com.stripe.model.PaymentIntent;
import com.stripe.model.PaymentMethod;
import com.stripe.model.Refund;
import com.stripe.model.Subscription;
import com.stripe.model.SubscriptionItem;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.net.Webhook;
import jp.heartlink.common.*;

import java.time.*;
import java.util.*;

/**
 * Stripe：Checkout（只保存卡，含 3D Secure）+ Billing（订阅）+ Payment Intents（单次）。
 * 付款发生在本系统的最终确认画面之后；续费由 Stripe 按期扣款，经 Webhook 通知。
 */
public class StripeProvider implements PaymentProvider {
    private final AppProps.Pay cfg;

    public StripeProvider(AppProps p) {
        cfg = p.pay();
        for (String s : new String[]{cfg.stripeSecret(), cfg.stripeWebhookSecret(), cfg.stripeProduct(), cfg.stripePublishable()})
            if (s == null || s.isBlank()) throw new IllegalStateException("使用 Stripe 须设置 STRIPE_SECRET、STRIPE_PUBLISHABLE、STRIPE_WEBHOOK_SECRET、STRIPE_PRODUCT");
        Stripe.apiKey = cfg.stripeSecret();
        Stripe.setMaxNetworkRetries(2);
    }

    private interface Call<T> { T run() throws StripeException; }
    private static <T> T call(Call<T> c) {
        try { return c.run(); }
        catch (StripeException e) { throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试"); }
    }
    private static RequestOptions key(String k) { return RequestOptions.builder().setIdempotencyKey(k).build(); }
    private static Map<String, Object> price(String product, int price, int months) {
        return Map.of("currency", "jpy", "product", product, "unit_amount", price, "recurring", Map.of("interval", "month", "interval_count", months));
    }

    @Override public String name() { return "stripe"; }

    @Override public Setup startSetup(long userId, String customerId, String returnUrl) {
        return call(() -> {
            String cus = customerId != null ? customerId : Customer.create(Map.of("metadata", Map.of("user", String.valueOf(userId))), key("cus-" + userId)).getId();
            Session s = Session.create(Map.of("mode", "setup", "customer", cus, "currency", "jpy", "payment_method_types", List.of("card"), "locale", "zh",
                "success_url", returnUrl + "?setup={CHECKOUT_SESSION_ID}", "cancel_url", returnUrl + "?cancel=1"));
            return new Setup(s.getId(), s.getUrl());
        });
    }

    @Override public Card finishSetup(String setupId) {
        return call(() -> {
            Session s = Session.retrieve(setupId, Map.of("expand", List.of("setup_intent.payment_method")), null);
            if (!"complete".equals(s.getStatus()) || s.getSetupIntentObject() == null) return null;
            PaymentMethod m = s.getSetupIntentObject().getPaymentMethodObject();
            return new Card(s.getCustomer(), m.getId(), m.getCard().getBrand(), m.getCard().getLast4());
        });
    }

    @Override public Result subscribe(Card card, String plan, int months, int price, String orderNo) {
        try {
            Subscription s = Subscription.create(Map.of("customer", card.customerId(), "default_payment_method", card.methodId(),
                "items", List.of(Map.of("price_data", price(cfg.stripeProduct(), price, months))), "payment_behavior", "allow_incomplete",
                "metadata", Map.of("order", orderNo, "plan", plan), "expand", List.of("latest_invoice.payments", "latest_invoice.confirmation_secret")), key(orderNo));
            Result r = first(s);
            if (r.status().equals("failed")) s.cancel();
            return r;
        } catch (CardException e) { return Result.failed(decline(e.getCode())); }
        catch (StripeException e) { throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试"); }
    }

    /** 新订阅第一期的付款结果。 */
    private Result first(Subscription s) {
        String pi = payment(s.getLatestInvoiceObject());
        return switch (s.getStatus()) {
            case "active", "trialing" -> Result.paid(pi, s.getId());
            case "canceled", "incomplete_expired" -> Result.failed("付款没有完成，请重试");
            default -> check(pi, s.getId());
        };
    }

    @Override public Result find(Card card, boolean subscription, String orderNo) {
        return call(() -> {
            if (subscription) {
                for (Subscription s : Subscription.list(Map.of("customer", card.customerId(), "status", "all", "limit", 20, "expand", List.of("data.latest_invoice.payments", "data.latest_invoice.confirmation_secret"))).getData())
                    if (orderNo.equals(s.getMetadata().get("order"))) return first(s);
            } else for (PaymentIntent p : PaymentIntent.list(Map.of("customer", card.customerId(), "limit", 20)).getData())
                if (orderNo.equals(p.getMetadata().get("order"))) return of(p, null);
            return NONE;
        });
    }

    private static String payment(Invoice i) {
        if (i == null) return null;
        if (i.getPayments() != null) for (InvoicePayment p : i.getPayments().getData()) if (p.getPayment() != null && p.getPayment().getPaymentIntent() != null) return p.getPayment().getPaymentIntent();
        return i.getConfirmationSecret() == null ? null : i.getConfirmationSecret().getClientSecret().split("_secret_")[0];
    }

    @Override public Result payOnce(Card card, int amount, String title, String orderNo) {
        try {
            return of(PaymentIntent.create(Map.of("amount", amount, "currency", "jpy", "customer", card.customerId(), "payment_method", card.methodId(), "confirm", true,
                "payment_method_types", List.of("card"), "description", title, "metadata", Map.of("order", orderNo)), key(orderNo)), null);
        } catch (CardException e) { return Result.failed(decline(e.getCode())); }
        catch (StripeException e) { throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试"); }
    }

    private static Result of(PaymentIntent p, String sub) {
        return switch (p.getStatus()) {
            case "succeeded" -> Result.paid(p.getId(), sub);
            case "requires_action", "requires_confirmation", "processing" -> new Result("action", p.getId(), sub, p.getClientSecret(), null);
            default -> new Result("failed", p.getId(), sub, null, decline(p.getLastPaymentError() == null ? null : p.getLastPaymentError().getCode()));
        };
    }

    @Override public Result check(String paymentId, String subscriptionId) {
        if (paymentId == null) return Result.failed("没有找到付款记录");
        return call(() -> of(PaymentIntent.retrieve(paymentId), subscriptionId));
    }

    static String decline(String code) {
        return switch (code == null ? "" : code) {
            case "insufficient_funds" -> "卡片余额或额度不足，请换一张卡";
            case "expired_card" -> "卡片已过期，请换一张卡";
            case "incorrect_cvc" -> "安全码不正确，请重新添加卡片";
            case "authentication_required", "payment_intent_authentication_failure" -> "没有完成本人验证，请重试";
            default -> "发卡行拒绝了这笔付款，请换一张卡或联系发卡行";
        };
    }

    @Override public void sync(Target t) {
        call(() -> {
            Subscription s = Subscription.retrieve(t.subscriptionId());
            if (Set.of("canceled", "incomplete_expired").contains(s.getStatus())) return s;
            if (t.ended()) return s.cancel();
            Map<String, Object> p = changes(t, s, Instant.now().getEpochSecond());
            return p.isEmpty() ? s : s.update(p);
        });
    }

    /** 只改和目标不一致的项目，重复调用没有副作用。 */
    static Map<String, Object> changes(Target t, Subscription s, long now) {
        Map<String, Object> p = new LinkedHashMap<>();
        SubscriptionItem it = s.getItems().getData().getFirst();
        long every = it.getPrice().getRecurring() == null || it.getPrice().getRecurring().getIntervalCount() == null ? 1 : it.getPrice().getRecurring().getIntervalCount();
        boolean term = every != t.months();
        if (it.getPrice().getUnitAmount() != t.price() || term) {
            p.put("items", List.of(Map.of("id", it.getId(), "price_data", price(it.getPrice().getProduct(), t.price(), t.months()))));
            p.put("metadata", Map.of("plan", t.plan()));
        }
        if (Boolean.TRUE.equals(s.getCancelAtPeriodEnd()) == t.renew()) p.put("cancel_at_period_end", !t.renew());
        if (t.methodId() != null && !t.methodId().equals(s.getDefaultPaymentMethod())) p.put("default_payment_method", t.methodId());
        boolean held = s.getPauseCollection() != null;
        long end = t.periodEnd().atZone(AppClock.JST).toEpochSecond();
        if (t.paused()) { if (!held) p.put("pause_collection", Map.of("behavior", "void")); }
        else {
            if (held) p.put("pause_collection", "");
            // 红娘服务暂停过：下次扣款日比 Stripe 记录的晚，顺延到新的日期。
            // 改了几个月付一次：不指定日期的话 Stripe 会从今天重新计算并马上扣款，所以固定在当期结束的那天
            if (end > now && (held || term || it.getCurrentPeriodEnd() < end - 86_400)) p.put("trial_end", end);
        }
        if (!p.isEmpty()) p.put("proration_behavior", "none");
        return p;
    }

    @Override public void cancelNow(String sub) {
        call(() -> {
            Subscription s = Subscription.retrieve(sub);
            return Set.of("canceled", "incomplete_expired").contains(s.getStatus()) ? s : s.cancel();
        });
    }

    @Override public Result retry(String sub, Card card, int amount, String orderNo) {
        try {
            Subscription s = Subscription.retrieve(sub);
            s.update(Map.of("default_payment_method", card.methodId()));
            Invoice i = Invoice.retrieve(s.getLatestInvoice(), Map.of("expand", List.of("payments")), null);
            if (!"paid".equals(i.getStatus())) i = i.pay(Map.of("payment_method", card.methodId(), "expand", List.of("payments")));
            return "paid".equals(i.getStatus()) ? Result.paid(payment(i), sub) : Result.failed(decline(null));
        } catch (CardException e) { return Result.failed(decline(e.getCode())); }
        catch (StripeException e) { throw new ApiException(502, "payment_provider", "支付服务暂时不可用，请稍后再试"); }
    }

    /** Webhook 丢失时的补救：到期后直接查询最近一张账单。 */
    @Override public Result renewal(String sub, LocalDateTime periodEnd) {
        return call(() -> {
            Subscription s = Subscription.retrieve(sub, Map.of("expand", List.of("latest_invoice.payments")), null);
            Invoice i = s.getLatestInvoiceObject();
            boolean due = i != null && i.getCreated() >= periodEnd.minusHours(1).atZone(AppClock.JST).toEpochSecond();
            if (due && "paid".equals(i.getStatus())) return Result.paid(payment(i), sub);
            if ("canceled".equals(s.getStatus())) return new Result("canceled", null, sub, null, null);
            return due && Set.of("past_due", "unpaid").contains(s.getStatus()) ? Result.failed(decline(null)) : NONE;
        });
    }

    @Override public boolean autoCharges() { return true; }

    @Override public String refund(String paymentId, int amount, String key) {
        return call(() -> Refund.create(Map.of("payment_intent", paymentId, "amount", amount), key(key)).getId());
    }

    /** 校验签名并转成内部通知；与订阅、订单无关的事件返回 null。 */
    public Notice parse(String payload, String signature) {
        Event e;
        try { e = Webhook.constructEvent(payload, signature, cfg.stripeWebhookSecret()); }
        catch (SignatureVerificationException | RuntimeException x) { throw ApiException.bad("签名无效"); }
        // 直接读原始 JSON，不受 Stripe 接口版本差异影响
        Map<String, Object> o = Json.obj(e.getDataObjectDeserializer().getRawJson());
        String type = e.getType();
        switch (type) {
            case "invoice.paid", "invoice.payment_failed" -> {
                String sub = str(o, "parent", "subscription_details", "subscription");
                if (sub == null) sub = str(o, "subscription");
                if (sub == null) return null;
                boolean first = "subscription_create".equals(o.get("billing_reason"));
                String order = first ? str(o, "parent", "subscription_details", "metadata", "order") : null;
                if (!first && !"subscription_cycle".equals(o.get("billing_reason"))) return null;
                Long end = null;
                if (o.get("lines") instanceof Map<?, ?> l && l.get("data") instanceof List<?> d && !d.isEmpty() && d.getFirst() instanceof Map<?, ?> x && x.get("period") instanceof Map<?, ?> p && p.get("end") instanceof Number n) end = n.longValue();
                boolean paid = type.equals("invoice.paid");
                // 新版接口的账单通知不带付款编号，需要再查一次
                String pi = str(o, "payment_intent");
                if (pi == null && paid) pi = call(() -> payment(Invoice.retrieve((String) o.get("id"), Map.of("expand", List.of("payments")), null)));
                return new Notice(e.getId(), type, paid ? "paid" : "failed", order, sub, pi, ((Number) o.getOrDefault(paid ? "amount_paid" : "amount_due", 0)).intValue(), paid ? null : decline(null),
                    end == null ? null : LocalDateTime.ofInstant(Instant.ofEpochSecond(end), AppClock.JST));
            }
            case "payment_intent.succeeded" -> {
                String order = str(o, "metadata", "order");
                return order == null ? null : new Notice(e.getId(), type, "paid", order, null, (String) o.get("id"), ((Number) o.get("amount")).intValue(), null, null);
            }
            case "customer.subscription.deleted" -> { return new Notice(e.getId(), type, "canceled", null, (String) o.get("id"), null, 0, null, null); }
            default -> { return null; }
        }
    }

    private static String str(Map<String, Object> o, String... path) {
        Object cur = o;
        for (String k : path) cur = cur instanceof Map<?, ?> m ? m.get(k) : null;
        return cur == null ? null : cur.toString();
    }
}
