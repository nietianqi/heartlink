package jp.heartlink.admin;

import java.lang.annotation.*;

/** 允许访问的角色；管理员始终可以。没有标注的接口只有管理员能用。 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface Role {
    String[] value();
    String REVIEWER = "reviewer", MATCHMAKER = "matchmaker", SUPPORT = "support", OPS = "ops", FINANCE = "finance";
    String ANY = "*", PUBLIC = "public";
}
