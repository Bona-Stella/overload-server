package com.overload.testfixture;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@TestConfiguration(proxyBeanMethods = false)
class BrowserOtpFixture {
    @Bean
    @Primary
    EmailOtpFixtures.FakeSender browserTestSender() { return new EmailOtpFixtures.FakeSender(); }
}
