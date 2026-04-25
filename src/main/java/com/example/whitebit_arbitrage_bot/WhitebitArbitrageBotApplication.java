package com.example.whitebit_arbitrage_bot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EntityScan(basePackages = "com.example.shop_monitor_bot.model")
@ConfigurationPropertiesScan
public class WhitebitArbitrageBotApplication {

    public static void main(String[] args) {
        SpringApplication.run(WhitebitArbitrageBotApplication.class, args);
    }
}
