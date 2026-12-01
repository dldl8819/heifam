package com.balancify.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class JpaSettingsTest {

    /**
     * Two results saved at once with players in common deadlocked on 2026-11-22: each flush updated
     * its players in participant order, and the two orders crossed. Ordered by primary key, every
     * flush takes the players' row locks in the same order, so one waits for the other instead.
     */
    @Test
    void ordersEachFlushsUpdatesByPrimaryKey() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
            .load("application", new ClassPathResource("application.yml"));

        assertThat(sources.getFirst().getProperty("spring.jpa.properties.hibernate.order_updates"))
            .hasToString("true");
    }
}
