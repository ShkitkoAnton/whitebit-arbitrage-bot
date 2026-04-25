package com.example.whitebit_arbitrage_bot.model;

import java.math.BigDecimal;
import java.util.List;

public class OrderBookData {

    public final BigDecimal bestAsk;
    public final BigDecimal bestBid;
    public final BigDecimal availableUsdt;
    public final List<BigDecimal[]> asks; // [price, amount]
    public final List<BigDecimal[]> bids; // [price, amount]

    public OrderBookData(BigDecimal bestAsk,
                         BigDecimal bestBid,
                         BigDecimal availableUsdt,
                         List<BigDecimal[]> asks,
                         List<BigDecimal[]> bids) {
        this.bestAsk       = bestAsk;
        this.bestBid       = bestBid;
        this.availableUsdt = availableUsdt;
        this.asks          = asks;
        this.bids          = bids;
    }
}
