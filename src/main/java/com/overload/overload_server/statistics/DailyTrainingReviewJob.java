package com.overload.overload_server.statistics;

import com.overload.overload_server.deload.DeloadPeriodLifecycle;
import com.overload.overload_server.deload.DeloadWeeklyFinalization;
import com.overload.overload_server.routine.WeeklyScheduleRotation;
import com.overload.overload_server.observability.JobObservability;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.function.LongSupplier;

@Configuration(proxyBeanMethods=false)
@EnableScheduling
@ConditionalOnProperty(name="overload.workout.review.enabled",havingValue="true",matchIfMissing=true)
class DailyTrainingReviewJob {
    private final DailyTrainingReviewService review;
    private final DeloadWeeklyFinalization weekly;
    private final DeloadPeriodLifecycle lifecycle;
    private final WeeklyScheduleRotation rotation;
    private final JobObservability jobs;
    DailyTrainingReviewJob(DailyTrainingReviewService review, DeloadWeeklyFinalization weekly,
            DeloadPeriodLifecycle lifecycle, WeeklyScheduleRotation rotation, JobObservability jobs){
        this.review=review;this.weekly=weekly;this.lifecycle=lifecycle;this.rotation=rotation;
        this.jobs = jobs;
    }
    @Scheduled(fixedDelayString="${overload.workout.review.delay-ms:60000}")
    void review(){
        run("deload-expiry", lifecycle::completeDuePeriods);
        run("routine-rotation", rotation::runBatch);
        run("training-review", review::reviewBatch);
        run("deload-weekly", weekly::runBatch);
    }
    /** JobObservability has already recorded the failure. The next tick retries it without holding back the other jobs. */
    private void run(String job, LongSupplier action) {
        try { jobs.run(job, action); } catch (RuntimeException recorded) { }
    }
}
