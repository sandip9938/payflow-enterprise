package com.payflow.ledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "com.payflow")
public class WalletLedgerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(WalletLedgerServiceApplication.class, args);
    }
}
