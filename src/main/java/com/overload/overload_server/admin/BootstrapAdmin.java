package com.overload.overload_server.admin;

import com.overload.overload_server.account.AccountTiers;
import java.sql.DriverManager;
import java.util.UUID;

/** Explicit offline operator command. Credentials come from the operator's environment. */
public final class BootstrapAdmin {
    private BootstrapAdmin() {}

    public static void main(String[] args) throws Exception {
        if (args.length!=2) throw new IllegalArgumentException("Usage: bootstrapAdmin DATABASE ACCOUNT_UUID");
        UUID user=UUID.fromString(args[1]);
        if (AccountTiers.isTest(user)) throw new IllegalArgumentException("Reserved account");
        String url=required("ADMIN_BOOTSTRAP_JDBC_URL");
        try (var connection=DriverManager.getConnection(url,required("ADMIN_BOOTSTRAP_DB_USER"),required("ADMIN_BOOTSTRAP_DB_PASSWORD"))) {
            connection.setAutoCommit(false);
            try (var statement=connection.createStatement()) {
                try (var db=statement.executeQuery("SELECT current_database(), recovery_service_open(false)")) {
                    if (!db.next() || !args[0].equals(db.getString(1)) || !db.getBoolean(2))
                        throw new IllegalStateException("Database or recovery gate mismatch");
                }
                statement.execute("SELECT pg_advisory_xact_lock(181840084)");
                try (var existing=statement.executeQuery("SELECT EXISTS(SELECT 1 FROM users WHERE admin_role='SUPER_ADMIN')")) {
                    existing.next();
                    if (existing.getBoolean(1)) throw new IllegalStateException("A SUPER_ADMIN already exists");
                }
            }
            try (var update=connection.prepareStatement("""
                UPDATE users u SET admin_role='SUPER_ADMIN',admin_version=admin_version+1
                WHERE id=? AND admin_role='USER' AND NOT suspended AND NOT recovery_auth_locked
                  AND EXISTS(SELECT 1 FROM auth_identities a WHERE a.user_id=u.id)
                  AND EXISTS(SELECT 1 FROM user_reauthentication_emails c WHERE c.user_id=u.id AND c.status='VERIFIED')
                """)) {
                update.setObject(1,user);
                if (update.executeUpdate()!=1) throw new IllegalStateException("Account is missing, reserved, locked or has no verified contact");
            }
            try (var audit=connection.prepareStatement("""
                INSERT INTO admin_activity(actor_id,target_id,action,result,request_id,reason,before_value,after_value)
                VALUES (?,?,'ADMIN_BOOTSTRAP','SUCCESS',?,'OPERATIONS','USER','SUPER_ADMIN')
                """)) {
                audit.setObject(1,user);audit.setObject(2,user);audit.setObject(3,UUID.randomUUID());audit.executeUpdate();
            }
            connection.commit();
            System.out.println("SUPER_ADMIN bootstrap committed for "+user+" in "+args[0]);
        }
    }

    private static String required(String name) {
        String value=System.getenv(name);
        if (value==null || value.isBlank()) throw new IllegalArgumentException("Missing "+name);
        return value;
    }
}
