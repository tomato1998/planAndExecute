package com.smartemployee;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SmartEmployeeApplication {

    public static void main(String[] args) {
        SpringApplication.run(SmartEmployeeApplication.class, args);
    }
}
