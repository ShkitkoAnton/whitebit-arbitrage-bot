package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.example.whitebit_arbitrage_bot.model.OrderBookData;
import com.example.whitebit_arbitrage_bot.persistence.Database;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
public class PaperTrader {

    private static final BigDecimal COMMISSION          = new BigDecimal("0.001");
    private static final BigDecimal MIN_DIFF_TO_BUY     = new BigDecimal("0.21");
    private static final BigDecimal MIN_PROFIT_TO_EXIT  = new BigDecimal("0.21");
    private static final BigDecimal EXIT_DIFF           = new BigDecimal("0.05");
    private static final BigDecimal STOP_LOSS           = new BigDecimal("-0.50");
    private static final BigDecimal HARD_STOP_LOSS      = new BigDecimal("-1.00");
    private static final BigDecimal BREAKEVEN           = new BigDecimal("0.20");
    private static final BigDecimal MIN_LIQUIDITY_RATIO = new BigDecimal("0.5");

    private static final long TIMEOUT_PROFIT_MS = 15 * 60 * 1000L;
    private static final long TIMEOUT_ANY_MS    = 60 * 60 * 1000L;

    private BigDecimal balance = new BigDecimal("100.00");

    private final Map<String, BigDecimal[]> openPositions    = new ConcurrentHashMap<>();
    private final Map<String, Long>         positionOpenTime = new ConcurrentHashMap<>();

    private int wins                    = 0;
    private int losses                  = 0;
    private int tradeCount              = 0;
    private BigDecimal totalCommissions = BigDecimal.ZERO;

    private final Database         database;
    private final LiquidityChecker liquidityChecker;
    private final SymbolMapper     symbolMapper;

    public PaperTrader(Database database,
                       LiquidityChecker liquidityChecker,
                       SymbolMapper symbolMapper) {
        this.database         = database;
        this.liquidityChecker = liquidityChecker;
        this.symbolMapper     = symbolMapper;
    }

    public void onTick(String symbol,
                       double binancePriceRaw,
                       double whitebitLastPriceRaw) {

        BigDecimal bn = BigDecimal.valueOf(binancePriceRaw);

        String whitebitSymbol = symbolMapper.toWhitebit(symbol);
        if (whitebitSymbol == null) return;

        OrderBookData ob = liquidityChecker.getOrderBook(whitebitSymbol);
        if (ob == null) return;

        BigDecimal diffAsk = ob.bestAsk.subtract(bn)
                .divide(bn, 10, RoundingMode.HALF_UP)
                .multiply(new BigDecimal("100"));

        // --- OPEN POSITION ---
        if (openPositions.isEmpty()) {
            if (diffAsk.compareTo(MIN_DIFF_TO_BUY.negate()) < 0) {

                if (ob.availableUsdt.compareTo(
                        balance.multiply(MIN_LIQUIDITY_RATIO)) < 0) {
                    log.warn(String.format("Low liquidity %s : $%.2f of $%.2f",
                            symbol, ob.availableUsdt.doubleValue(), balance.doubleValue()));
                    return;
                }

                BigDecimal effectiveAsk = liquidityChecker
                        .calcEffectivePrice(ob.asks, balance);
                if (effectiveAsk == null) return;

                BigDecimal realDiffAsk = effectiveAsk.subtract(bn)
                        .divide(bn, 10, RoundingMode.HALF_UP)
                        .multiply(new BigDecimal("100"));

                BigDecimal commission  = balance.multiply(COMMISSION)
                        .setScale(8, RoundingMode.HALF_UP);
                BigDecimal spent       = balance.subtract(commission);
                BigDecimal coinsAmount = spent.divide(
                        effectiveAsk, 8, RoundingMode.HALF_UP);

                openPositions.put(symbol, new BigDecimal[]{
                        effectiveAsk, coinsAmount, balance});
                positionOpenTime.put(symbol, System.currentTimeMillis());
                totalCommissions = totalCommissions.add(commission);

                log.info(String.format(
                        "BUY %s | bestAsk=%.8f effectiveAsk=%.8f | " +
                                "bn=%.8f | diffAsk=%.4f%% realDiff=%.4f%% | " +
                                "balance=$%.4f | coins=%.8f | commission=$%.4f",
                        symbol,
                        ob.bestAsk.doubleValue(),
                        effectiveAsk.doubleValue(),
                        bn.doubleValue(),
                        diffAsk.doubleValue(),
                        realDiffAsk.doubleValue(),
                        balance.doubleValue(),
                        coinsAmount.doubleValue(),
                        commission.doubleValue()));
            }
            return;
        }

        // --- CLOSE POSITION ---
        BigDecimal[] position = openPositions.get(symbol);
        if (position == null) return;

        BigDecimal entryPrice  = position[0];
        BigDecimal coinsAmount = position[1];
        BigDecimal usedCapital = position[2];

        BigDecimal effectiveBid = liquidityChecker
                .calcEffectiveBidPrice(ob.bids, coinsAmount);
        if (effectiveBid == null) return;

        BigDecimal pnlPercent = effectiveBid.subtract(entryPrice)
                .divide(entryPrice, 10, RoundingMode.HALF_UP)
                .multiply(new BigDecimal("100"));

        BigDecimal diffBid = effectiveBid.subtract(bn)
                .divide(bn, 10, RoundingMode.HALF_UP)
                .multiply(new BigDecimal("100"));

        long timeInPosition = System.currentTimeMillis()
                - positionOpenTime.getOrDefault(symbol, System.currentTimeMillis());
        boolean inProfit = pnlPercent.compareTo(BigDecimal.ZERO) > 0;

        boolean diffConverged = diffBid.abs().compareTo(EXIT_DIFF) < 0
                && pnlPercent.compareTo(MIN_PROFIT_TO_EXIT) > 0;

        boolean stopLossHit = pnlPercent.compareTo(STOP_LOSS) < 0
                && diffAsk.compareTo(BigDecimal.ZERO) >= 0;

        boolean hardStopLoss = pnlPercent.compareTo(HARD_STOP_LOSS) < 0;

        boolean timeoutHit =
                (inProfit
                        && pnlPercent.compareTo(BREAKEVEN) > 0
                        && timeInPosition > TIMEOUT_PROFIT_MS)
                        || (timeInPosition > TIMEOUT_ANY_MS);

        if (diffConverged || stopLossHit || hardStopLoss || timeoutHit) {

            BigDecimal grossValue   = coinsAmount.multiply(effectiveBid)
                    .setScale(8, RoundingMode.HALF_UP);
            BigDecimal commission   = grossValue.multiply(COMMISSION)
                    .setScale(8, RoundingMode.HALF_UP);
            BigDecimal receivedUsdt = grossValue.subtract(commission)
                    .setScale(8, RoundingMode.HALF_UP);

            BigDecimal newBalance = balance
                    .subtract(usedCapital)
                    .add(receivedUsdt)
                    .setScale(8, RoundingMode.HALF_UP);

            BigDecimal pnl = newBalance.subtract(balance)
                    .setScale(8, RoundingMode.HALF_UP);

            totalCommissions = totalCommissions.add(commission);
            tradeCount++;
            if (pnl.compareTo(BigDecimal.ZERO) > 0) wins++; else losses++;

            String reason = diffConverged ? "converged"
                    : hardStopLoss ? "hard stop"
                    : timeoutHit   ? "timeout"
                    : "stop loss";
            long minutesHeld = timeInPosition / 60000;

            log.info(String.format(
                    "%s SELL %s [%s] | " +
                            "entryAsk=%.8f effectiveBid=%.8f | " +
                            "diffBid=%.4f%% | pnl%%=%.4f%% | PnL=$%.6f | " +
                            "time=%dmin | old=$%.4f | new=$%.4f | " +
                            "commission=$%.4f | W/L=%d/%d",
                    pnl.compareTo(BigDecimal.ZERO) > 0 ? "WIN" : "LOSS",
                    symbol, reason,
                    entryPrice.doubleValue(),
                    effectiveBid.doubleValue(),
                    diffBid.doubleValue(),
                    pnlPercent.doubleValue(),
                    pnl.doubleValue(),
                    minutesHeld,
                    balance.doubleValue(),
                    newBalance.doubleValue(),
                    commission.doubleValue(),
                    wins, losses));

            BigDecimal oldBalance = balance;
            balance = newBalance;
            openPositions.remove(symbol);
            positionOpenTime.remove(symbol);

            database.saveTrade(
                    symbol,
                    entryPrice.doubleValue(),
                    effectiveBid.doubleValue(),
                    oldBalance.doubleValue(),
                    pnl.doubleValue(),
                    pnlPercent.doubleValue(),
                    commission.doubleValue()
            );
        }
    }

    public BigDecimal getBalance()          { return balance; }
    public int getWins()                    { return wins; }
    public int getLosses()                  { return losses; }
    public int getTradeCount()              { return tradeCount; }
    public BigDecimal getTotalCommissions() { return totalCommissions; }

    public String getOpenPositionInfo() {
        if (openPositions.isEmpty()) return "none";
        StringBuilder sb = new StringBuilder();
        openPositions.forEach((sym, pos) -> {
            long timeMs = System.currentTimeMillis()
                    - positionOpenTime.getOrDefault(sym, System.currentTimeMillis());
            sb.append(String.format(
                    "%s | entryAsk=%.8f | coins=%.8f | capital=$%.4f | %dmin",
                    sym, pos[0].doubleValue(), pos[1].doubleValue(),
                    pos[2].doubleValue(), timeMs / 60000));
        });
        return sb.toString();
    }
}
