package jp.heartlink.billing;

import jp.heartlink.common.Row;

import java.util.*;

/** 由别的模块卖的单次商品：单次牵线、线下活动、成婚费。下单、扣款、收据和退款统一由 Billing 处理。 */
public interface Shop {
    /** title 会写进订单和收据；terms 是最终确认画面的内容。 */
    record Goods(String title, int amount, List<Map<String, Object>> terms) {}

    /** 结账时的商品代码，如 SINGLE。 */
    String item();
    /** 订单类型，如 single。 */
    String kind();
    /** 确认现在可以买，并给出金额；不能买时抛 ApiException。 */
    Goods quote(long userId, long ref);
    /** 已付款，交付商品。在事务里调用；返回不能交付的原因时，自动全额退款。 */
    String deliver(Row order, long ref);
    /** 退款已完成。full：已经全部退回；revoke：退款申请人要求收回权益。在事务里调用。 */
    default void refunded(Row order, long ref, boolean full, boolean revoke) {}
}
