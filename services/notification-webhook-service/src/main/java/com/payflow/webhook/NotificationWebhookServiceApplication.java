package com.payflow.webhook;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.payflow")
public class NotificationWebhookServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationWebhookServiceApplication.class, args);
    }
}
