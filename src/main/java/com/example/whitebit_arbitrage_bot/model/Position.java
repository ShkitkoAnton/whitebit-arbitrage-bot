package com.example.whitebit_arbitrage_bot.model;

import java.math.BigDecimal;

public class Position {

    public BigDecimal avgEntryPrice;
    public BigDecimal coinsAmount;
    public BigDecimal usedCapital;
    public BigDecimal smaShortAtEntry;
    public BigDecimal smaLongAtEntry;
    public BigDecimal peakPrice;
    public int        entryCount;

    public Position(BigDecimal entryPrice, BigDecimal coinsAmount,
                    BigDecimal usedCapital, BigDecimal smaShort, BigDecimal smaLong) {
        this.avgEntryPrice   = entryPrice;
        this.coinsAmount     = coinsAmount;
        this.usedCapital     = usedCapital;
        this.smaShortAtEntry = smaShort;
        this.smaLongAtEntry  = smaLong;
        this.peakPrice       = entryPrice;
        this.entryCount      = 1;
    }
}
