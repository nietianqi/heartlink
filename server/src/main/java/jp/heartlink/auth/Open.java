package jp.heartlink.auth;

import java.lang.annotation.*;

/** 不登录也能访问的接口。 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Open {}
