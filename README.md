# whitebit-arbitrage-bot

A Spring Boot application that monitors real-time price discrepancies between **Binance** and **WhiteBit** exchanges and executes a mean-reversion trading strategy on WhiteBit.

## How It Works

The bot subscribes to WhiteBit's WebSocket feed and receives live price updates for 15 USDT trading pairs. When the WhiteBit price deviates significantly below its short-term SMA (and below the long-term SMA), the bot treats it as a temporary dislocation and opens a position, expecting the price to revert to the mean.

### Trading Strategy

1. **Entry signal** — WhiteBit price drops below a dynamic threshold relative to the 6h SMA (default ≈ −0.25% to −1.50% depending on market conditions and time of day)
2. **Confirmation** — price must also be below the 12h SMA and show a reversal in the 10-tick micro-window
3. **Position sizing** — 50% of per-symbol capital at −0.40% deviation, 100% at −0.60%
4. **Pyramid entries** — up to 3 entries if the price continues dropping and reversal is confirmed
5. **Exit** — trailing stop, mean reversion (price returns to SMA entry level), or stop-loss

### Dynamic Thresholds

Entry thresholds adapt to each pair's 48h price range and time of day (Warsaw timezone):

| Period              | Multiplier |
|---------------------|------------|
| Weekday daytime     | 0.7×       |
| Weekday night       | 1.5×       |
| Weekend night       | 2.0×       |

An asymmetry factor further adjusts the threshold based on the historical downside vs. upside ratio.

### Monitored Pairs (15 total)

`XRP`, `ADA`, `DOGE`, `LTC`, `SUI`, `SOL`, `DOT`, `AAVE`, `ATOM`, `FIL`, `NEAR`, `LINK`, `AVAX`, `ICP`, `TON`

---

## Tech Stack

- **Java 17**, **Spring Boot 3.2.5**
- **Java-WebSocket** — real-time price feed from WhiteBit WSS
- **Jackson** — JSON parsing for REST API responses
- **SQLite** (`sqlite-jdbc`) — persistent storage for positions, balances, trades, and signals
- **Lombok** — `@Slf4j` logging, `@Data` for config
- **SLF4J + Logback** — structured logging with 14-day rolling file appender

---

## Project Structure

```
src/main/java/com/example/shop_monitor_bot/
├── ShopMonitorBotApplication.java   # Entry point
├── SymbolMapper.java                # Binance ↔ WhiteBit symbol mapping
│
├── config/
│   └── TradingConfig.java           # @ConfigurationProperties — all tunable parameters
│
├── model/
│   ├── OrderBookData.java           # Order book snapshot (asks/bids)
│   └── Position.java                # Open position state
│
├── trading/
│   ├── MeanReversionTrader.java     # Core strategy: entry, add, exit logic
│   ├── ThresholdCalculator.java     # Dynamic buy threshold per pair
│   ├── SmaService.java              # SMA-360 / SMA-720 windows + reversal detection
│   ├── LiquidityChecker.java        # Order book fetch with 1s cache; effective price calc
│   └── PaperTrader.java             # Legacy paper-trading simulation
│
├── watcher/
│   └── WhitebitWebSocketWatcher.java  # WSS subscriber → MeanReversionTrader.onTick()
│
├── analysis/
│   ├── KlineAnalyzer.java           # CLI tool: 48h pair ranking + hourly heatmap
│   └── PairFinder.java              # CLI tool: find new common Binance/WhiteBit pairs
│
├── persistence/
│   └── Database.java                # SQLite — signals, trades, positions, balances
│
└── airdrop/                         # TON airdrop parser (work in progress)
    ├── Airdrop.java
    ├── ChainParser.java
    ├── TonAirdropParser.java
    ├── ScamFilter.java
    └── DuplicateFilter.java
```

---

## Setup

### Prerequisites

- Java 17+
- Maven 3.8+
- A Telegram bot token ([@BotFather](https://t.me/BotFather))

### 1. Clone and configure

```bash
git clone <repo-url>
cd shop-monitor-bot
cp .env.example .env
```

Edit `.env` and fill in your Telegram credentials:

```env
TELEGRAM_BOT_TOKEN=your_token_here
TELEGRAM_BOT_USERNAME=your_bot_username
TELEGRAM_CHAT_ID=your_chat_id
```

### 2. Run

```bash
./mvnw spring-boot:run
```

The bot will:
1. Fetch 720 minutes of historical klines to warm up SMA windows
2. Calculate dynamic entry thresholds for each pair
3. Connect to WhiteBit WebSocket and start processing ticks after a 1-minute warmup

### 3. Logs

Logs are written to `logs/trading-bot.log` (rolling daily, 14-day retention) and to stdout.

---

## Configuration

All trading parameters live in `application.properties` under the `trading.*` prefix and can be overridden without recompiling.

| Property | Default | Description |
|---|---|---|
| `trading.capital-per-symbol` | `20.00` | USD allocated per trading pair |
| `trading.commission` | `0.001` | Exchange commission rate (0.1%) |
| `trading.min-profit-percent` | `0.25` | Minimum profit % to close (normal conditions) |
| `trading.max-entries` | `3` | Max pyramid entries per position |
| `trading.warmup-ms` | `60000` | Startup warmup period before trading |
| `trading.trail-drop` | `-0.05` | Trailing stop drop % from peak |
| `trading.min-liquidity` | `0.5` | Min liquidity ratio vs trade size |
| `trading.timezone` | `Europe/Warsaw` | Timezone for time-of-day logic |
| `trading.active-hours-start` | `17` | Active hours start (higher profit target) |
| `trading.active-hours-end` | `21` | Active hours end |
| `trading.threshold.default-value` | `-0.25` | Fallback entry threshold |
| `trading.threshold.ratio` | `0.15` | Fraction of 48h range used as threshold |
| `trading.threshold.min` | `-0.40` | Minimum (least aggressive) threshold |
| `trading.threshold.max` | `-1.50` | Maximum (most aggressive) threshold |

---

## Analysis Tools

Two `CommandLineRunner` utilities are included for research (disabled in normal operation by commenting out `@Component`):

**`KlineAnalyzer`** — fetches 48h candles for all pairs and prints:
- Pair ranking by hourly volatility, volume, stability, and composite score
- 48h price ranges (min/avg/max)
- 7-day hourly return heatmap

**`PairFinder`** — compares Binance and WhiteBit USDT pairs and reports new pairs not yet in `SymbolMapper`

---

## Database Schema

SQLite file `trading.db` (excluded from git):

| Table | Purpose |
|---|---|
| `positions` | Currently open positions (survives restart) |
| `balances` | Per-symbol capital (survives restart) |
| `trades` | Closed trade history |
| `signals` | Price discrepancy events |
