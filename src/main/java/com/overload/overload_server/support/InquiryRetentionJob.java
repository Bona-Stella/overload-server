package com.overload.overload_server.support;

import com.overload.overload_server.observability.JobObservability;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Answered inquiries are deleted 30 days after completion. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class InquiryRetentionJob {
    private final SupportInquiries inquiries;
    private final JobObservability jobs;

    InquiryRetentionJob(SupportInquiries inquiries, JobObservability jobs) {
        this.inquiries = inquiries;
        this.jobs = jobs;
    }

    @Scheduled(cron = "0 45 3 * * *", zone = "Asia/Seoul")
    void deleteExpired() {
        try { jobs.run("inquiry-retention", inquiries::deleteExpired); }
        catch (RuntimeException failure) {
            // The next scheduled run retries; JobObservability already recorded the failed run.
        }
    }
}
