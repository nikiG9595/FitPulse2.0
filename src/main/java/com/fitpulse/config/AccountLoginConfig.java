package com.fitpulse.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Password sign-in. A blocked account is refused only after its password matched,
 * so the "blocked" message never tells a stranger anything about an account.
 * (Kept apart from SecurityConfig, which web-layer slice tests import without a UserDetailsService.)
 */
@Configuration
public class AccountLoginConfig {
    @Bean
    public DaoAuthenticationProvider fitPulseAuthenticationProvider(UserDetailsService userDetails, PasswordEncoder passwords) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(passwords);
        provider.setUserDetailsService(userDetails);
        provider.setPreAuthenticationChecks(user -> { });
        provider.setPostAuthenticationChecks(user -> {
            if (!user.isAccountNonLocked()) throw new LockedException("Account is blocked");
        });
        return provider;
    }
}
