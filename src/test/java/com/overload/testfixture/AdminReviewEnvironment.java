package com.overload.testfixture;

import com.overload.overload_server.OverloadServerApplication;
import com.overload.overload_server.account.AccountProvisioningService;
import com.overload.overload_server.account.VerifiedIdentity;
import com.overload.overload_server.admin.BootstrapAdmin;
import com.overload.overload_server.auth.email.EmailOtpService;
import com.overload.overload_server.auth.email.OtpEmailSender;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Test classpath only; binds a named, isolated DB and a loopback-only mailbox. */
public final class AdminReviewEnvironment {
    private static final String URL="jdbc:postgresql://127.0.0.1:15490/overload_admin_review";
    private static final String EMAIL="admin-review@example.invalid";
    private static final String MEMBER="member-review@example.invalid";
    private static Path mailbox;

    public static void main(String[] args) throws Exception {
        if (args.length!=1) throw new IllegalArgumentException("Review directory required");
        var directory=Path.of(args[0]).toAbsolutePath().normalize();
        mailbox=directory.resolve("mailbox.txt");
        var settings=new Properties();
        try(var stream=Files.newInputStream(directory.resolve("review.properties"))) { settings.load(stream); }
        String password=settings.getProperty("dbPassword");
        var direct=new JdbcTemplate(new DriverManagerDataSource(URL,"overload_admin_review",password));
        if (!"overload_admin_review".equals(direct.queryForObject("SELECT current_database()",String.class)))
            throw new IllegalStateException("Incorrect review database");
        try(var app=new SpringApplicationBuilder(OverloadServerApplication.class,Mailbox.class)
            .web(WebApplicationType.SERVLET).run(
                "--spring.profiles.active=local,integration","--spring.config.location=classpath:/application.yaml",
                "--server.address=127.0.0.1","--server.port=15190",
                "--spring.datasource.url="+URL,"--spring.datasource.username=overload_admin_review","--spring.datasource.password="+password,
                "--overload.session.cookie.secure=false","--OTP_HMAC_KEY="+settings.getProperty("otpKey"),
                "--EMAIL_AES_KEY="+settings.getProperty("aesKey"),"--EMAIL_SEARCH_HMAC_KEY="+settings.getProperty("searchKey"),
                "--ROUTINE_SHARE_HMAC_KEY="+settings.getProperty("shareKey"),
                "--OTP_EMAIL_ENABLED=false","--EMAIL_LOGIN_ENABLED=true","--GOOGLE_OIDC_ENABLED=false",
                "--OVERLOAD_ADMIN_ORIGIN=http://127.0.0.1:4180","--OVERLOAD_ADMIN_SIGNUP_URL=http://127.0.0.1:4175/",
                "--OVERLOAD_ADMIN_DEMO_RESET_ENABLED=true",
                "--OVERLOAD_APP_LATEST_VERSION="+System.getenv().getOrDefault("ADMIN_REVIEW_PWA_LATEST","0.1.0"),
                "--OVERLOAD_APP_MINIMUM_SUPPORTED_VERSION="+System.getenv().getOrDefault("ADMIN_REVIEW_PWA_MINIMUM","0.1.0"),
                "--overload.workout.review.enabled=false","--overload.workout.expiry.enabled=false")) {
            var jdbc=app.getBean(JdbcTemplate.class);
            var accounts=app.getBean(AccountProvisioningService.class);
            var otp=app.getBean(EmailOtpService.class);
            var mail=app.getBean(ReviewSender.class);
            if (jdbc.queryForObject("SELECT count(*) FROM users",Long.class)==0) {
                var operator=accounts.provision(VerifiedIdentity.email(EMAIL),"검수 관리자");
                accounts.provision(VerifiedIdentity.email(MEMBER),"검수 회원");
                String nonce=UUID.randomUUID().toString();
                var challenge=otp.request(EMAIL,"127.0.0.1",nonce);
                otp.verify(EMAIL,challenge,mail.codes.get(challenge),"127.0.0.1",nonce);
                // The first-role command is deliberately invoked only by this explicit fixture launcher.
                BootstrapAdmin.main(new String[]{"overload_admin_review",operator.id().toString()});
            }
            System.out.println("ADMIN_REVIEW_READY port=15190 account="+EMAIL+" mailbox="+mailbox);
            Thread.currentThread().join();
        } catch (Exception failure) {
            for(Throwable cause=failure;cause!=null;cause=cause.getCause()) {
                String message=String.valueOf(cause.getMessage()).replace(password,"[redacted]");
                for(String key:List.of("otpKey","aesKey","searchKey","shareKey")) message=message.replace(settings.getProperty(key),"[redacted]");
                System.err.println(cause.getClass().getSimpleName()+": "+message);
            }
            throw failure;
        }
    }

    @TestConfiguration(proxyBeanMethods=false)
    static class Mailbox {
        @Bean @org.springframework.context.annotation.Primary ReviewSender reviewSender() { return new ReviewSender(); }
        /** The one-click review sign-in repeats often, so only its own requests start with fresh sign-in limits. */
        @Bean WebMvcConfigurer reviewLogin(JdbcTemplate jdbc) {
            return new WebMvcConfigurer() {
                @Override public void addInterceptors(InterceptorRegistry registry) {
                    registry.addInterceptor(new HandlerInterceptor() {
                        @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
                            if ("1".equals(request.getHeader("X-Overload-Review-Otp"))) {
                                jdbc.update("DELETE FROM email_otp_rate_limits WHERE purpose='LOGIN'");
                                jdbc.update("UPDATE email_otp_limits SET last_issued_at=NULL,failed_attempts=0 WHERE purpose='LOGIN'");
                            }
                            return true;
                        }
                    }).addPathPatterns("/api/v1/admin/auth/email-otp/request");
                }
            };
        }
    }

    static final class ReviewSender implements OtpEmailSender {
        final Map<UUID,String> codes=new ConcurrentHashMap<>();
        public boolean ready(){return true;}
        public void send(Message message){
            if(!message.recipient().endsWith("@example.invalid")) throw new IllegalArgumentException("Review uses synthetic email only");
            codes.put(message.issuanceId(),message.code());
            append(message.recipient()+" "+message.code()+" "+java.time.Instant.now());
        }
        public void sendContactChanged(ContactChanged message){}
        public void sendInvitation(UUID id,String recipient,String signupUrl){
            if(!recipient.endsWith("@example.invalid")) throw new IllegalArgumentException("Review uses synthetic email only");
            append("INVITATION "+recipient+" "+id);
        }
        private synchronized void append(String line){
            try{Files.writeString(mailbox,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
            catch(java.io.IOException failure){throw new IllegalStateException("Review mailbox unavailable",failure);}
        }
    }
}
