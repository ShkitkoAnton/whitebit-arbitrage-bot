package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SmaServiceTest {

    private static final String SYM = "XRPUSDT";
    private SmaService smaService;

    @BeforeEach
    void setUp() {
        SymbolMapper symbolMapper = mock(SymbolMapper.class);
        when(symbolMapper.getSymbols()).thenReturn(Collections.emptyMap());
        smaService = new SmaService(symbolMapper);
    }

    // ===================== isReversing =====================

    @Test
    void isReversingReturnsFalseWithoutEnoughTicks() {
        // Add fewer than the 10-tick micro-window requirement
        for (int i = 0; i < 9; i++) smaService.addTick(SYM, 1.00);
        assertThat(smaService.isReversing(SYM)).isFalse();
    }

    @Test
    void isReversingReturnsTrueAfterBounceAbove010Pct() {
        // Drop to minimum, then bounce 0.15% → above 0.10% threshold
        for (int i = 0; i < 9; i++) smaService.addTick(SYM, 1.00);
        smaService.addTick(SYM, 1.0015); // current > min by 0.15%
        assertThat(smaService.isReversing(SYM)).isTrue();
    }

    @Test
    void isReversingReturnsFalseWhenNoBounce() {
        // All ticks flat — current == min → no reversal
        for (int i = 0; i < 10; i++) smaService.addTick(SYM, 1.00);
        assertThat(smaService.isReversing(SYM)).isFalse();
    }

    @Test
    void isReversingReturnsFalseForTinyBounce() {
        // Bounce of 0.05% → below 0.10% threshold
        for (int i = 0; i < 9; i++) smaService.addTick(SYM, 1.00);
        smaService.addTick(SYM, 1.0005);
        assertThat(smaService.isReversing(SYM)).isFalse();
    }

    // ===================== isReversingStrong =====================

    @Test
    void isReversingStrongReturnsFalseForModerateBounce() {
        // 0.15% bounce satisfies isReversing but NOT isReversingStrong (needs 0.20%)
        for (int i = 0; i < 9; i++) smaService.addTick(SYM, 1.00);
        smaService.addTick(SYM, 1.0015);

        assertThat(smaService.isReversing(SYM)).isTrue();
        assertThat(smaService.isReversingStrong(SYM)).isFalse();
    }

    @Test
    void isReversingStrongReturnsTrueAbove020Pct() {
        for (int i = 0; i < 9; i++) smaService.addTick(SYM, 1.00);
        smaService.addTick(SYM, 1.0021); // 0.21% bounce
        assertThat(smaService.isReversingStrong(SYM)).isTrue();
    }

    // ===================== isMarketInDowntrend =====================

    @Test
    void isMarketInDowntrendWhenMostSymbolsBelowSma() {
        String[] symbols = {"A", "B", "C", "D", "E"};
        // SMA = 100 for all symbols
        List<double[]> history = smaHistory(100.0);
        for (String sym : symbols) smaService.initFromHistory(sym, history);

        // All 5 prices at 98.5 → 1.5% below SMA → downtrend
        Map<String, Double> prices = Map.of("A", 98.5, "B", 98.5, "C", 98.5, "D", 98.5, "E", 98.5);
        assertThat(smaService.isMarketInDowntrend(prices)).isTrue();
    }

    @Test
    void isMarketNotInDowntrendWhenFewSymbolsBelowSma() {
        String[] symbols = {"A", "B", "C", "D", "E"};
        List<double[]> history = smaHistory(100.0);
        for (String sym : symbols) smaService.initFromHistory(sym, history);

        // Only 1/5 (20%) below SMA by >1% → not a downtrend (needs 70%)
        Map<String, Double> prices = Map.of("A", 98.5, "B", 101.0, "C", 101.0, "D", 101.0, "E", 101.0);
        assertThat(smaService.isMarketInDowntrend(prices)).isFalse();
    }

    @Test
    void isMarketInDowntrendAtExactlySeventyPercent() {
        String[] symbols = {"A", "B", "C", "D", "E", "F", "G", "H", "I", "J"};
        List<double[]> history = smaHistory(100.0);
        for (String sym : symbols) smaService.initFromHistory(sym, history);

        // 7/10 = 70% below SMA by >1% → exactly at threshold → downtrend
        Map<String, Double> prices = Map.of(
                "A", 98.5, "B", 98.5, "C", 98.5, "D", 98.5,
                "E", 98.5, "F", 98.5, "G", 98.5,
                "H", 101.0, "I", 101.0, "J", 101.0);
        assertThat(smaService.isMarketInDowntrend(prices)).isTrue();
    }

    /** Produces SMA_SHORT_SIZE candles all with close = price, so SMA = price. */
    private List<double[]> smaHistory(double price) {
        return IntStream.range(0, SmaService.SMA_SHORT_SIZE)
                .mapToObj(i -> new double[]{0, 0, price, 0, 0, 0, 0})
                .collect(Collectors.toList());
    }
}
