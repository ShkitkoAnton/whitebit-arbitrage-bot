package com.example.whitebit_arbitrage_bot.trading;

import com.example.whitebit_arbitrage_bot.SymbolMapper;
import com.example.whitebit_arbitrage_bot.config.TradingConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ThresholdCalculatorTest {

    private ThresholdCalculator calculator;

    @BeforeEach
    void setUp() {
        SymbolMapper symbolMapper = mock(SymbolMapper.class);
        when(symbolMapper.getSymbols()).thenReturn(Collections.emptyMap());

        ThresholdCalculator real = new ThresholdCalculator(symbolMapper, new TradingConfig());
        calculator = spy(real);

        // Fix timeMultiplier to 1.0 so tests are deterministic regardless of time-of-day
        doReturn(1.0).when(calculator).timeMultiplier();

        calculator.init();
    }

    @Test
    void returnsDefaultThresholdForEmptyCandles() {
        assertThat(calculator.calcThreshold(List.of()))
                .isEqualByComparingTo("-0.25");
    }

    @Test
    void thresholdClampedToMinForSmallRange() {
        // range ≈ 2% → raw ≈ −0.30% → above MIN (−0.40%) → clamped up to −0.40%
        BigDecimal result = calculator.calcThreshold(candles(0.99, 1.00, 1.01));
        assertThat(result).isEqualByComparingTo("-0.40");
    }

    @Test
    void thresholdClampedToMaxForLargeRange() {
        // range = 200% → raw ≈ −30% → below MAX (−1.50%) → clamped to −1.50%
        BigDecimal result = calculator.calcThreshold(candles(0.50, 1.00, 1.50));
        assertThat(result).isEqualByComparingTo("-1.50");
    }

    @Test
    void thresholdInRangeForTypicalVolatility() {
        // range ≈ 5% → raw ≈ −0.77% → stays within [−1.50, −0.40]
        BigDecimal result = calculator.calcThreshold(candles(0.975, 1.00, 1.025));
        assertThat(result)
                .isGreaterThanOrEqualTo(new BigDecimal("-1.50"))
                .isLessThanOrEqualTo(new BigDecimal("-0.40"));
    }

    @Test
    void downsideBiasProducesMoreAggressiveThreshold() {
        // upside-skewed: most of range is above avg → asymmetry < 1 → threshold less negative
        BigDecimal upsideSkewed  = calculator.calcThreshold(candles(0.985, 0.987, 1.015));

        // downside-skewed: most of range is below avg → asymmetry > 1 → threshold more negative
        BigDecimal downsideSkewed = calculator.calcThreshold(candles(0.985, 1.013, 1.015));

        assertThat(downsideSkewed).isLessThan(upsideSkewed);
    }

    /**
     * Builds a minimal candle list: [0]=ts, [1]=open, [2]=close, [3]=high, [4]=low, [5]=vol, [6]=quoteVol
     */
    private List<double[]> candles(double low, double close, double high) {
        return IntStream.range(0, 10)
                .mapToObj(i -> new double[]{0, 0, close, high, low, 0, 0})
                .collect(Collectors.toList());
    }
}
