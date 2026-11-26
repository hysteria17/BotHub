package dev.bothub;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "spring.flyway.enabled=false",
            "spring.data.redis.password="
        })
class BotHubApplicationTest {
    @Test
    void configuresWebApplication(@Autowired WebApplicationContext context) {
        assertNotNull(context.getBean(DispatcherServlet.class));
    }
}
