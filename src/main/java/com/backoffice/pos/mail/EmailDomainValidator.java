package com.backoffice.pos.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.util.Hashtable;

/**
 * Checks that an email address is well-formed (has an "@" and a dotted domain).
 *
 * <p>A DNS MX/A probe is run only as an ADVISORY log — it is never used to reject
 * a signup. Server DNS resolvers behave differently from a developer's machine
 * (different root servers, EDNS, timeouts), which caused valid domains like
 * gmail.com to be falsely rejected while others passed. The real proof that a
 * mailbox exists is the verification link we email, so a well-formed address is
 * always allowed through to that step.
 */
@Component
public class EmailDomainValidator {

    private static final Logger log = LoggerFactory.getLogger(EmailDomainValidator.class);

    public boolean hasMailDomain(String email) {
        if (email == null) {
            return false;
        }
        int at = email.lastIndexOf('@');
        if (at <= 0 || at == email.length() - 1) {
            return false;
        }
        String domain = email.substring(at + 1).trim();
        if (domain.isEmpty() || !domain.contains(".")) {
            return false;
        }
        logDnsAdvisory(domain);
        return true;
    }

    /** Best-effort DNS check, for logging only — it never affects the result. */
    private void logDnsAdvisory(String domain) {
        try {
            Hashtable<String, String> env = new Hashtable<>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "3000");
            env.put("com.sun.jndi.dns.timeout.retries", "1");
            DirContext ctx = new InitialDirContext(env);
            try {
                Attributes attrs = ctx.getAttributes(domain, new String[]{"MX", "A"});
                if (attrs.get("MX") == null && attrs.get("A") == null) {
                    log.info("Signup email domain {} has no MX/A record (allowed anyway)", domain);
                }
            } finally {
                ctx.close();
            }
        } catch (Exception e) {
            log.debug("DNS advisory for {} unavailable: {}", domain, e.getMessage());
        }
    }
}
