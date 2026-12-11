package com.easybi.common;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The system clock as a bean, so time-dependent features (schedules, feed, greeting) can be tested. */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    @Bean
    Clock systemClock() {
        return Clock.systemUTC();
    }
}
