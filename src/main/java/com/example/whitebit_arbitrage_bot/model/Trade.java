package com.example.whitebit_arbitrage_bot.model;

import java.time.LocalDateTime;

public class Trade {

//    @Id
//    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long signalId;
    private String symbol;
    private Double entryPrice;
    private Double exitPrice;
    private Double capital;
    private Double pnl;
    private Double pnlPercent;
    private Double commission;
    private LocalDateTime createdAt;
    private LocalDateTime closedAt;

    public Trade() {}

    public Trade(Long signalId, String symbol, Double entryPrice, Double capital) {
        this.signalId = signalId;
        this.symbol = symbol;
        this.entryPrice = entryPrice;
        this.capital = capital;
        this.commission = capital * 0.001;
        this.createdAt = LocalDateTime.now();
    }

    public void close(Double exitPrice) {
        this.exitPrice = exitPrice;
        double bought = capital * (1 - 0.001);
        double coins = bought / entryPrice;
        double sold = coins * exitPrice * (1 - 0.001);
        this.pnl = sold - capital;
        this.pnlPercent = (pnl / capital) * 100;
        this.commission = capital * 0.001 * 2;
        this.closedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getSignalId() { return signalId; }
    public String getSymbol() { return symbol; }
    public Double getEntryPrice() { return entryPrice; }
    public Double getExitPrice() { return exitPrice; }
    public Double getCapital() { return capital; }
    public Double getPnl() { return pnl; }
    public Double getPnlPercent() { return pnlPercent; }
    public Double getCommission() { return commission; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getClosedAt() { return closedAt; }
}