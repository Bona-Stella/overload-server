package com.overload.overload_server.workoutsession;

import com.overload.overload_server.catalog.BaselineCatalogFixture;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Properties;

/** Explicit isolated non-web worker for the admin review database only. */
public final class AdminReviewDemoWorker {
    private static final String URL="jdbc:postgresql://127.0.0.1:15490/overload_admin_review";
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");

    public static void main(String[] args) throws Exception {
        if (args.length!=1) throw new IllegalArgumentException("Review directory required");
        var config=new Properties();
        try(var input=Files.newInputStream(Path.of(args[0]).resolve("review.properties"))) { config.load(input); }
        var source=new BaselineTrainingPlan(BaselineTrainingPlan.SOURCE);
        try(var app=BaselineTrainingCommand.start(URL,"overload_admin_review",config.getProperty("dbPassword"),false,
                config.getProperty("aesKey"),config.getProperty("searchKey"))) {
            var jdbc=app.getBean(JdbcTemplate.class);
            if (!"overload_admin_review".equals(jdbc.queryForObject("SELECT current_database()",String.class)))
                throw new IllegalStateException("Incorrect review database");
            app.getEnvironment().getPropertySources().addFirst(new MapPropertySource("adminReviewWorker",
                Map.of("OVERLOAD_ADMIN_DEMO_RESET_ENABLED",true)));
            if (jdbc.queryForObject("SELECT count(*) FROM standard_exercise",Long.class)==0) BaselineCatalogFixture.load(jdbc);
            LocalDate completed=null;
            while (!Thread.currentThread().isInterrupted()) {
                LocalDate today=LocalDate.now(KST);
                try {
                    boolean pending=Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM admin_demo_reset WHERE result='PENDING')",Boolean.class));
                    if (!today.equals(completed) || pending) {
                        var plan=source.generate(today);
                        BaselineTrainingReplay.clock(plan.days().getFirst().date().atStartOfDay(KST).toInstant());
                        var result=PublicDemoMaintenance.restoreAdminReview(app,source,plan);
                        System.out.println("ADMIN_REVIEW_DEMO result="+result.get("result")+" generation="+result.get("generation"));
                        completed=today;
                    }
                    PublicDemoMaintenance.markWorker(jdbc,"SUCCESS");
                } catch (RuntimeException failure) {
                    PublicDemoMaintenance.markWorker(jdbc,"FAILED");
                    System.err.println("ADMIN_REVIEW_DEMO_FAILED "+failure.getClass().getSimpleName());
                }
                Thread.sleep(15000);
            }
        }
    }
}
