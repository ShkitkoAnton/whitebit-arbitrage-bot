package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.example.whitebit_arbitrage_bot.config.TradingConfig;
import com.example.whitebit_arbitrage_bot.model.OrderBookData;
import com.example.whitebit_arbitrage_bot.model.Position;
import com.example.whitebit_arbitrage_bot.persistence.Database;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
public class MeanReversionTrader {

    private long   startTime = 0;
    private ZoneId zone;

    private final Map<String, BigDecimal>      balances         = new ConcurrentHashMap<>();
    private final Map<String, Double>          currentPrices    = new ConcurrentHashMap<>();
    private final Map<String, Long>            lastTradeTime    = new ConcurrentHashMap<>();
    private final Map<String, Position>        openPositions    = new ConcurrentHashMap<>();
    private final Map<String, Long>            positionOpenTime = new ConcurrentHashMap<>();
    private final Map<String, Integer>         wins             = new ConcurrentHashMap<>();
    private final Map<String, Integer>         losses           = new ConcurrentHashMap<>();
    private final Map<String, Deque<double[]>> tradeVolumes     = new ConcurrentHashMap<>();

    private int        tradeCount       = 0;
    private BigDecimal totalCommissions = BigDecimal.ZERO;

    private final Database            database;
    private final LiquidityChecker    liquidityChecker;
    private final SymbolMapper        symbolMapper;
    private final SmaService          smaService;
    private final ThresholdCalculator thresholdCalc;
    private final TradingConfig       cfg;

    public MeanReversionTrader(Database database,
                               LiquidityChecker liquidityChecker,
                               SymbolMapper symbolMapper,
                               SmaService smaService,
                               ThresholdCalculator thresholdCalc,
                               TradingConfig cfg) {
        this.database         = database;
        this.liquidityChecker = liquidityChecker;
        this.symbolMapper     = symbolMapper;
        this.smaService       = smaService;
        this.thresholdCalc    = thresholdCalc;
        this.cfg              = cfg;
    }

    @PostConstruct
    public void init() {
        zone = ZoneId.of(cfg.getTimezone());

        symbolMapper.getSymbols().keySet().forEach(symbol -> {
            balances.put(symbol, cfg.getCapitalPerSymbol());
            wins.put(symbol, 0);
            losses.put(symbol, 0);
        });

        startTime = System.currentTimeMillis();
        log.info(String.format("Total balance: $%.4f (%d pairs x $%.2f) | Warmup %d min...",
                getBalance().doubleValue(), balances.size(),
                cfg.getCapitalPerSymbol().doubleValue(), cfg.getWarmupMs() / 60000));

        database.loadBalances().forEach((sym, bal) -> {
            if (balances.containsKey(sym)) {
                balances.put(sym, bal);
                log.info(String.format("Balance restored %s: $%.4f", sym, bal.doubleValue()));
            }
        });

        database.loadPositions().forEach((sym, data) -> {
            Position pos = new Position(
                    BigDecimal.valueOf(data[0]),
                    BigDecimal.valueOf(data[1]),
                    BigDecimal.valueOf(data[2]),
                    BigDecimal.valueOf(data[3]),
                    BigDecimal.valueOf(data[4]));
            pos.peakPrice  = BigDecimal.valueOf(data[5]);
            pos.entryCount = (int) data[6];
            openPositions.put(sym, pos);
            positionOpenTime.put(sym, (long) data[7]);
            log.info(String.format("Position restored %s | avg=%.8f | coins=%.8f | entries=%d",
                    sym, data[0], data[1], (int) data[6]));
        });
    }

    // ===================== MAIN TICK =====================

    public void onTick(String symbol, double whitebitPrice) {
        currentPrices.put(symbol, whitebitPrice);
        if (!smaService.isReady(symbol)) return;

        double smaShort = smaService.getSmaShort(symbol);
        double smaLong  = smaService.getSmaLong(symbol);

        BigDecimal wb       = BigDecimal.valueOf(whitebitPrice);
        BigDecimal avgShort = BigDecimal.valueOf(smaShort);
        BigDecimal avgLong  = BigDecimal.valueOf(smaLong);

        BigDecimal deviationShort = deviation(wb, avgShort);
        BigDecimal deviationLong  = deviation(wb, avgLong);

        String whitebitSymbol = symbolMapper.toWhitebit(symbol);
        if (whitebitSymbol == null) return;

        BigDecimal symbolBalance = balances.getOrDefault(symbol, cfg.getCapitalPerSymbol());
        smaService.addTick(symbol, whitebitPrice);

        if (openPositions.containsKey(symbol)) {
            tryAddToPosition(symbol, whitebitSymbol, symbolBalance, deviationShort, avgShort);
            tryClosePosition(symbol, whitebitSymbol, symbolBalance, wb, deviationShort,
                    deviationLong, smaShort, smaLong);
        } else {
            tryOpenPosition(symbol, whitebitSymbol, symbolBalance, wb, avgShort, avgLong,
                    deviationShort, deviationLong, whitebitPrice, smaShort, smaLong);
        }
    }

    // ===================== OPEN POSITION =====================

    private void tryOpenPosition(String symbol, String whitebitSymbol,
                                 BigDecimal symbolBalance,
                                 BigDecimal wb, BigDecimal avgShort, BigDecimal avgLong,
                                 BigDecimal deviationShort, BigDecimal deviationLong,
                                 double whitebitPrice, double smaShort, double smaLong) {
        if (System.currentTimeMillis() - startTime < cfg.getWarmupMs()) return;

        BigDecimal threshold  = thresholdCalc.getThreshold(symbol);
        boolean belowShortSMA = deviationShort.compareTo(threshold) < 0;
        boolean belowDailyAvg = wb.compareTo(avgLong) < 0;
        boolean reversing     = smaService.isMarketInDowntrend(currentPrices)
                ? smaService.isReversingStrong(symbol)
                : smaService.isReversing(symbol);

        if (!belowShortSMA || !belowDailyAvg || !reversing) return;

        if (smaService.isMarketInDowntrend(currentPrices)) {
            if (deviationShort.compareTo(new BigDecimal("-1.00")) >= 0) return;
            log.warn(String.format("Downtrend — strong signal %s (%.4f%%)",
                    symbol, deviationShort.doubleValue()));
        }

        BigDecimal tradeAmount = calcTradeAmount(symbolBalance, deviationShort);
        if (tradeAmount.compareTo(BigDecimal.ZERO) <= 0) return;

        OrderBookData ob = liquidityChecker.getOrderBook(whitebitSymbol);
        if (ob == null) return;

        if (ob.availableUsdt.compareTo(tradeAmount.multiply(cfg.getMinLiquidity())) < 0) {
            log.warn(String.format("Low liquidity %s : $%.2f", symbol, ob.availableUsdt.doubleValue()));
            return;
        }

        BigDecimal effectiveAsk = liquidityChecker.calcEffectivePrice(ob.asks, tradeAmount);
        if (effectiveAsk == null) return;

        BigDecimal minExit = minExitPrice(effectiveAsk);
        if (minExit.compareTo(avgLong) >= 0) return;

        BigDecimal commission  = tradeAmount.multiply(cfg.getCommission()).setScale(8, RoundingMode.HALF_UP);
        BigDecimal coinsAmount = tradeAmount.subtract(commission)
                .divide(effectiveAsk, 8, RoundingMode.HALF_UP);

        openPositions.put(symbol, new Position(
                effectiveAsk, coinsAmount, tradeAmount, avgShort, avgLong));
        positionOpenTime.put(symbol, System.currentTimeMillis());
        smaService.clearMicroPrices(symbol);
        totalCommissions = totalCommissions.add(commission);

        database.savePosition(symbol, openPositions.get(symbol), System.currentTimeMillis());
        database.saveBalance(symbol, symbolBalance.subtract(tradeAmount));

        log.info(String.format(
                "BUY %s | price=%.8f effectiveAsk=%.8f | " +
                        "smaShort=%.8f (%.4f%%) | smaLong=%.8f (%.4f%%) | " +
                        "amount=$%.4f of $%.4f | coins=%.8f | commission=$%.4f",
                symbol, whitebitPrice, effectiveAsk.doubleValue(),
                smaShort, deviationShort.doubleValue(),
                smaLong, deviationLong.doubleValue(),
                tradeAmount.doubleValue(), symbolBalance.doubleValue(),
                coinsAmount.doubleValue(), commission.doubleValue()));
    }

    // ===================== ADD TO POSITION =====================

    private void tryAddToPosition(String symbol, String whitebitSymbol,
                                  BigDecimal symbolBalance,
                                  BigDecimal deviationShort, BigDecimal avgShort) {
        Position pos = openPositions.get(symbol);
        if (pos == null || pos.entryCount >= cfg.getMaxEntries()) return;

        boolean strongerSignal = deviationShort.compareTo(
                deviation(pos.avgEntryPrice, avgShort).subtract(new BigDecimal("0.20"))) < 0;
        boolean canAddMore = symbolBalance.subtract(pos.usedCapital)
                .compareTo(new BigDecimal("8.00")) >= 0;
        boolean reversing = smaService.isMarketInDowntrend(currentPrices)
                ? smaService.isReversingStrong(symbol)
                : smaService.isReversing(symbol);

        if (!strongerSignal || !canAddMore || !reversing) return;

        BigDecimal available = symbolBalance.subtract(pos.usedCapital);
        BigDecimal addAmount = calcTradeAmount(available, deviationShort);
        if (addAmount.compareTo(BigDecimal.ZERO) <= 0) return;

        OrderBookData ob = liquidityChecker.getOrderBook(whitebitSymbol);
        if (ob == null) return;

        BigDecimal effectiveAsk = liquidityChecker.calcEffectivePrice(ob.asks, addAmount);
        if (effectiveAsk == null) return;

        BigDecimal commission   = addAmount.multiply(cfg.getCommission()).setScale(8, RoundingMode.HALF_UP);
        BigDecimal newCoins     = addAmount.subtract(commission)
                .divide(effectiveAsk, 8, RoundingMode.HALF_UP);
        BigDecimal totalCapital = pos.usedCapital.add(addAmount);
        BigDecimal newAvgPrice  = pos.avgEntryPrice.multiply(pos.usedCapital)
                .add(effectiveAsk.multiply(addAmount))
                .divide(totalCapital, 8, RoundingMode.HALF_UP);

        pos.avgEntryPrice = newAvgPrice;
        pos.coinsAmount   = pos.coinsAmount.add(newCoins);
        pos.usedCapital   = totalCapital;
        pos.entryCount++;
        totalCommissions  = totalCommissions.add(commission);

        database.savePosition(symbol, pos,
                positionOpenTime.getOrDefault(symbol, System.currentTimeMillis()));
        database.saveBalance(symbol, symbolBalance.subtract(totalCapital));

        log.info(String.format(
                "ADD %s | price=%.8f avg=%.8f | coins=%.8f | capital=$%.4f | entries=%d",
                symbol, effectiveAsk.doubleValue(), newAvgPrice.doubleValue(),
                pos.coinsAmount.doubleValue(), totalCapital.doubleValue(), pos.entryCount));
    }

    // ===================== CLOSE POSITION =====================

    private void tryClosePosition(String symbol, String whitebitSymbol,
                                  BigDecimal symbolBalance, BigDecimal wb,
                                  BigDecimal deviationShort, BigDecimal deviationLong,
                                  double smaShort, double smaLong) {
        Position pos = openPositions.get(symbol);
        if (pos == null) return;

        OrderBookData ob = liquidityChecker.getOrderBook(whitebitSymbol);
        if (ob == null) return;

        BigDecimal effectiveBid = liquidityChecker.calcEffectiveBidPrice(ob.bids, pos.coinsAmount);
        if (effectiveBid == null) return;

        if (effectiveBid.compareTo(pos.peakPrice) > 0) pos.peakPrice = effectiveBid;

        BigDecimal dropFromPeak      = deviation(effectiveBid, pos.peakPrice);
        BigDecimal pnlPercent        = deviation(effectiveBid, pos.avgEntryPrice);
        BigDecimal devFromShortEntry = deviation(effectiveBid, pos.smaShortAtEntry);
        BigDecimal devFromLongEntry  = deviation(effectiveBid, pos.smaLongAtEntry);
        long       timeInPosition    = System.currentTimeMillis()
                - positionOpenTime.getOrDefault(symbol, System.currentTimeMillis());

        boolean downtrend     = smaService.isMarketInDowntrend(currentPrices);
        boolean isActiveHours = java.time.LocalTime.now(zone).getHour() >= cfg.getActiveHoursStart()
                && java.time.LocalTime.now(zone).getHour() < cfg.getActiveHoursEnd();

        BigDecimal minProfit = downtrend       ? new BigDecimal("0.50")
                             : isActiveHours   ? new BigDecimal("0.40")
                             : cfg.getMinProfitPercent();

        boolean inProfit     = pnlPercent.compareTo(minProfit) > 0;
        boolean trailingStop = dropFromPeak.compareTo(
                downtrend ? new BigDecimal("-0.15") : cfg.getTrailDrop()) < 0
                && inProfit && !smaService.isReversing(symbol);

        BigDecimal sellThreshold = downtrend ? new BigDecimal("0.50") : BigDecimal.ZERO;
        boolean meanReverted = devFromShortEntry.compareTo(sellThreshold) >= 0
                && devFromLongEntry.compareTo(sellThreshold) >= 0
                && inProfit;

        BigDecimal stopLossPrice = BigDecimal.valueOf(
                smaService.getLongWindow(symbol).stream()
                        .mapToDouble(Double::doubleValue).min().orElse(0))
                .multiply(new BigDecimal("0.95"));

        List<Double> micro = new ArrayList<>(smaService.getMicroPrices(symbol));
        int sz = micro.size();
        boolean recovering = sz >= 10 &&
                micro.subList(sz - 3, sz).stream().mapToDouble(Double::doubleValue).average().orElse(0) >
                micro.stream().mapToDouble(Double::doubleValue).average().orElse(0);

        boolean stopLossHit = effectiveBid.compareTo(stopLossPrice) < 0 && !recovering;

        if (!trailingStop && !meanReverted && !stopLossHit) return;

        BigDecimal grossValue   = pos.coinsAmount.multiply(effectiveBid)
                .setScale(8, RoundingMode.HALF_UP);
        BigDecimal commission   = grossValue.multiply(cfg.getCommission())
                .setScale(8, RoundingMode.HALF_UP);
        BigDecimal receivedUsdt = grossValue.subtract(commission)
                .setScale(8, RoundingMode.HALF_UP);
        BigDecimal newBalance   = receivedUsdt
                .add(symbolBalance.subtract(pos.usedCapital).max(BigDecimal.ZERO))
                .setScale(8, RoundingMode.HALF_UP);
        BigDecimal pnl          = receivedUsdt.subtract(pos.usedCapital)
                .setScale(8, RoundingMode.HALF_UP);

        totalCommissions = totalCommissions.add(commission);
        tradeCount++;
        if (pnl.compareTo(BigDecimal.ZERO) > 0) wins.merge(symbol, 1, Integer::sum);
        else                                      losses.merge(symbol, 1, Integer::sum);

        String reason = trailingStop ? "trailing stop" : meanReverted ? "mean reversion" : "stop loss";

        log.info(String.format(
                "%s SELL %s [%s] | entry=%.8f exit=%.8f | " +
                        "peak=%.8f drop=%.4f%% | entries=%d | " +
                        "devShort=%.4f%% devLong=%.4f%% | " +
                        "pnl%%=%.4f%% | PnL=$%.6f | time=%dmin | " +
                        "balance=$%.4f | commission=$%.4f | W/L=%d/%d",
                pnl.compareTo(BigDecimal.ZERO) > 0 ? "WIN" : "LOSS",
                symbol, reason,
                pos.avgEntryPrice.doubleValue(), effectiveBid.doubleValue(),
                pos.peakPrice.doubleValue(), dropFromPeak.doubleValue(),
                pos.entryCount,
                devFromShortEntry.doubleValue(), devFromLongEntry.doubleValue(),
                pnlPercent.doubleValue(), pnl.doubleValue(),
                timeInPosition / 60000,
                newBalance.doubleValue(), commission.doubleValue(),
                wins.getOrDefault(symbol, 0), losses.getOrDefault(symbol, 0)));

        balances.put(symbol, newBalance);
        openPositions.remove(symbol);
        positionOpenTime.remove(symbol);
        lastTradeTime.put(symbol, System.currentTimeMillis());

        database.deletePosition(symbol);
        database.saveBalance(symbol, newBalance);
        database.saveTrade(symbol,
                pos.avgEntryPrice.doubleValue(), effectiveBid.doubleValue(),
                pos.usedCapital.doubleValue(), pnl.doubleValue(),
                pnlPercent.doubleValue(), commission.doubleValue());
    }

    // ===================== VOLUME =====================

    public void onTrade(String symbol, double price, double amount, boolean isSell) {
        Deque<double[]> trades = tradeVolumes.computeIfAbsent(symbol, k -> new ArrayDeque<>());
        trades.addLast(new double[]{System.currentTimeMillis(), amount, isSell ? 1 : 0});
        long cutoff = System.currentTimeMillis() - 5 * 60 * 1000L;
        while (!trades.isEmpty() && trades.peekFirst()[0] < cutoff) trades.pollFirst();
    }

    // ===================== STATS =====================

    public void printStats(BigDecimal currentPrice, String symbol) {
        if (!smaService.isReady(symbol)) return;

        double smaShort = smaService.getSmaShort(symbol);
        double smaLong  = smaService.getSmaLong(symbol);
        double devShort = (currentPrice.doubleValue() - smaShort) / smaShort * 100;
        double devLong  = (currentPrice.doubleValue() - smaLong)  / smaLong  * 100;

        BigDecimal balance = balances.getOrDefault(symbol, cfg.getCapitalPerSymbol());
        Position   pos     = openPositions.get(symbol);

        String posInfo;
        if (pos != null) {
            BigDecimal minExit = minExitPrice(pos.avgEntryPrice);
            posInfo = String.format("entry=%.8f | minExit=%.8f | entries=%d",
                    pos.avgEntryPrice.doubleValue(), minExit.doubleValue(), pos.entryCount);
        } else {
            posInfo = "no position";
        }

        boolean inWarmup = System.currentTimeMillis() - startTime < cfg.getWarmupMs();
        String warmupStr = inWarmup ? String.format(" [warmup %ds]",
                (cfg.getWarmupMs() - (System.currentTimeMillis() - startTime)) / 1000) : "";

        log.info(String.format(
                "  %-12s | price=%.8f | smaS=%.8f (%+.4f%%) | smaL=%.8f (%+.4f%%) | " +
                        "balance=$%.4f | W/L=%d/%d | %s%s",
                symbol, currentPrice.doubleValue(),
                smaShort, devShort, smaLong, devLong,
                balance.doubleValue(),
                wins.getOrDefault(symbol, 0), losses.getOrDefault(symbol, 0),
                posInfo, warmupStr));
    }

    public String getOpenPositionInfo() {
        if (openPositions.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder();
        openPositions.forEach((sym, pos) -> {
            long timeMs = System.currentTimeMillis()
                    - positionOpenTime.getOrDefault(sym, System.currentTimeMillis());
            sb.append(String.format(
                    "%s | avg=%.8f | peak=%.8f | coins=%.8f | entries=%d | %dmin | ",
                    sym, pos.avgEntryPrice.doubleValue(),
                    pos.peakPrice.doubleValue(), pos.coinsAmount.doubleValue(),
                    pos.entryCount, timeMs / 60000));
        });
        return sb.toString().replaceAll(" \\| $", "");
    }

    public BigDecimal getBalance() {
        return balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public int getTradeCount()              { return tradeCount; }
    public BigDecimal getTotalCommissions() { return totalCommissions; }

    // ===================== HELPERS =====================

    private BigDecimal calcTradeAmount(BigDecimal balance, BigDecimal deviation) {
        double dev = deviation.doubleValue();
        if (dev <= -0.60) return balance;
        if (dev <= -0.40) return balance.multiply(new BigDecimal("0.50"))
                .setScale(8, RoundingMode.HALF_UP);
        return BigDecimal.ZERO;
    }

    private BigDecimal deviation(BigDecimal price, BigDecimal base) {
        return price.subtract(base)
                .divide(base, 10, RoundingMode.HALF_UP)
                .multiply(new BigDecimal("100"));
    }

    private BigDecimal minExitPrice(BigDecimal entryPrice) {
        return entryPrice.multiply(
                        BigDecimal.ONE
                                .add(cfg.getCommission().multiply(new BigDecimal("2")))
                                .add(cfg.getMinProfitPercent().divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP)))
                .setScale(8, RoundingMode.HALF_UP);
    }
}
