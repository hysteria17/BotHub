package dev.bothub;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import dev.bothub.auth.persistence.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

@SpringBootTest(
        properties = {
            "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "spring.flyway.enabled=false",
            "spring.data.redis.password="
        })
class BotHubApplicationTest {
    @MockitoBean private UserRepository users;

    @Test
    void configuresWebApplication(@Autowired WebApplicationContext context) {
        assertNotNull(context.getBean(DispatcherServlet.class));
    }
}
