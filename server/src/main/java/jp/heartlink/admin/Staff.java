package jp.heartlink.admin;

/** 当前登录的后台人员。 */
public record Staff(long id, String login, String name, String role, boolean lead, String ip) {
    public boolean admin() { return role.equals("admin"); }
    public boolean is(String... roles) { return admin() || java.util.List.of(roles).contains(role); }
}
