package io.github.akshaycu.paytrace;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PaytraceApplication {
    public static void main(String[] args) {
        SpringApplication.run(PaytraceApplication.class, args);
    }
}
