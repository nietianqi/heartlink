package jp.heartlink.common;

import org.springframework.stereotype.Component;

import java.time.*;
import java.time.temporal.ChronoUnit;

/** 全系统唯一的时间来源：日本时间。测试里可以拨动。 */
@Component
public class AppClock {
    public static final ZoneId JST = ZoneId.of("Asia/Tokyo");
    private volatile Duration offset = Duration.ZERO;
    private volatile LocalDateTime fixed;

    public LocalDateTime now() {
        LocalDateTime f = fixed;
        return f != null ? f : LocalDateTime.now(JST).plus(offset).truncatedTo(ChronoUnit.MILLIS);
    }

    public LocalDate today() { return now().toLocalDate(); }

    /** 推荐日与每日额度：每天 5:00 换日。 */
    public LocalDate appDay() { return appDay(now()); }

    public static LocalDate appDay(LocalDateTime t) { return t.minusHours(5).toLocalDate(); }

    public static int age(LocalDate birth, LocalDate on) { return Period.between(birth, on).getYears(); }

    public void setFixed(LocalDateTime t) { fixed = t; }
    public void advance(Duration d) { if (fixed != null) fixed = fixed.plus(d); else offset = offset.plus(d); }
}
