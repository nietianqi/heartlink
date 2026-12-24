package jp.heartlink;

import jp.heartlink.common.AppProps;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(AppProps.class)
public class App {
    public static void main(String[] args) {
        // 部分 Windows 环境的临时目录不能建本地套接字（报 Unable to establish loopback connection），改用当前目录
        if (System.getProperty("os.name").startsWith("Windows") && System.getProperty("jdk.net.unixdomain.tmpdir") == null)
            System.setProperty("jdk.net.unixdomain.tmpdir", System.getProperty("user.dir"));
        SpringApplication.run(App.class, args);
    }
}
