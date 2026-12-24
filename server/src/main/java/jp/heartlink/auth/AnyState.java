package jp.heartlink.auth;

import java.lang.annotation.*;

/** 候补、待注销、停用等状态下也能访问的接口；appeal=true 时，封禁后的申诉会话也能访问。 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface AnyState { boolean appeal() default false; }
