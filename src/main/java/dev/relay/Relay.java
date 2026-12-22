package dev.relay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@SpringBootApplication
@EnableScheduling
public class Relay {
    public static void main(String[] args) { SpringApplication.run(Relay.class,args); }

    @Bean InMemoryUserDetailsManager users(@Value("${OPERATOR_PASSWORD}") String password) {
        if (password.length()<16) throw new IllegalArgumentException("Use a 16+ character operator password");
        return new InMemoryUserDetailsManager(User.withUsername("operator")
            .password("{bcrypt}"+new BCryptPasswordEncoder().encode(password)).roles("OPERATOR").build());
    }

    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(r -> r
            .requestMatchers("/actuator/health/**","/actuator/prometheus").permitAll()
            .anyRequest().authenticated()).formLogin(f -> f.permitAll()).build();
    }
}
