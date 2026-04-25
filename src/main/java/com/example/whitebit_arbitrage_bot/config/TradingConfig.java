package com.example.whitebit_arbitrage_bot.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

@Data
@ConfigurationProperties(prefix = "trading")
public class TradingConfig {

    private BigDecimal capitalPerSymbol = new BigDecimal("20.00");
    private BigDecimal commission       = new BigDecimal("0.001");
    private BigDecimal minProfitPercent = new BigDecimal("0.25");
    private int        maxEntries       = 3;
    private long       warmupMs         = 60_000;
    private BigDecimal trailDrop        = new BigDecimal("-0.05");
    private BigDecimal minLiquidity     = new BigDecimal("0.5");
    private String     timezone         = "Europe/Warsaw";
    private int        activeHoursStart = 17;
    private int        activeHoursEnd   = 21;
    private int        statsWindow      = 720;
    private double     minDiffToSave    = 0.15;
    private BigDecimal sampleCapital    = new BigDecimal("100");

    private Threshold threshold = new Threshold();

    @Data
    public static class Threshold {
        private BigDecimal defaultValue           = new BigDecimal("-0.25");
        private double     ratio                  = 0.15;
        private BigDecimal min                    = new BigDecimal("-0.40");
        private BigDecimal max                    = new BigDecimal("-1.50");
        private double     nightMultiplier        = 1.5;
        private double     weekendNightMultiplier = 2.0;
        private double     dayMultiplier          = 0.7;
        private int        nightStart             = 23;
        private int        nightEnd               = 8;
        private int        dayStart               = 8;
        private int        dayEnd                 = 22;
    }
}
