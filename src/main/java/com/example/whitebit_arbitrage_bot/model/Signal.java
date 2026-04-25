package com.example.whitebit_arbitrage_bot.model;

import java.time.LocalDateTime;

public class Signal {

//    @Id
//    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String symbol;
    private Double binancePrice;
    private Double whitebitPrice;
    private Double diffPercent;
    private String direction;
    private LocalDateTime createdAt;

    public Signal() {}

    public Signal(String symbol, Double binancePrice, Double whitebitPrice,
                  Double diffPercent, String direction) {
        this.symbol = symbol;
        this.binancePrice = binancePrice;
        this.whitebitPrice = whitebitPrice;
        this.diffPercent = diffPercent;
        this.direction = direction;
        this.createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getSymbol() { return symbol; }
    public Double getBinancePrice() { return binancePrice; }
    public Double getWhitebitPrice() { return whitebitPrice; }
    public Double getDiffPercent() { return diffPercent; }
    public String getDirection() { return direction; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}