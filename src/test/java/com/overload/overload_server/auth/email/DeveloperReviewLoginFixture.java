package com.overload.overload_server.auth.email;

import com.overload.overload_server.account.InternalTestAccount;
import org.springframework.context.support.GenericApplicationContext;

public final class DeveloperReviewLoginFixture {
    private DeveloperReviewLoginFixture() { }

    public static void register(GenericApplicationContext context, String code) {
        context.registerBean("developerReviewLogin", LocalCatalogLogin.class,
                () -> new LocalCatalogLogin(code, InternalTestAccount.ID), definition -> definition.setPrimary(true));
    }
}
