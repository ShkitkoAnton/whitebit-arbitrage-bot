package com.example.whitebit_arbitrage_bot;

import org.springframework.stereotype.Component;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class SymbolMapper {

    private static final Map<String, String> SYMBOLS;

    static {
        Map<String, String> map = new LinkedHashMap<>();
        // Поточні
        map.put("XRPUSDT",  "XRP_USDT");
        map.put("ADAUSDT",  "ADA_USDT");
        map.put("DOGEUSDT", "DOGE_USDT");
        map.put("LTCUSDT",  "LTC_USDT");
        map.put("SUIUSDT",  "SUI_USDT");
        // UNI прибираємо — 0 угод за добу, низька стаб
        // Нові
        map.put("SOLUSDT",  "SOL_USDT");
        map.put("DOTUSDT",  "DOT_USDT");
        map.put("AAVEUSDT", "AAVE_USDT");
        map.put("ATOMUSDT", "ATOM_USDT");
        map.put("FILUSDT",  "FIL_USDT");
        map.put("NEARUSDT", "NEAR_USDT");
        map.put("LINKUSDT", "LINK_USDT");
        map.put("AVAXUSDT", "AVAX_USDT");
        map.put("ICPUSDT",  "ICP_USDT");
        map.put("TONUSDT",  "TON_USDT");
        SYMBOLS = Collections.unmodifiableMap(map);
    }

    public Map<String, String> getSymbols() { return SYMBOLS; }

    // Додаємо Map для зворотного маппінгу
    private static final Map<String, String> WHITEBIT_TO_BINANCE;

    static {
        Map<String, String> reverse = new LinkedHashMap<>();
        SYMBOLS.forEach((binance, whitebit) -> reverse.put(whitebit, binance));
        WHITEBIT_TO_BINANCE = Collections.unmodifiableMap(reverse);
    }

    public String toBinance(String whitebitSymbol) {
        return WHITEBIT_TO_BINANCE.get(whitebitSymbol);
    }

    public String toWhitebit(String binanceSymbol) { return SYMBOLS.get(binanceSymbol); }
}