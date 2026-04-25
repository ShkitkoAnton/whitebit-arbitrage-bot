package com.example.whitebit_arbitrage_bot.persistence;

import com.example.whitebit_arbitrage_bot.model.Position;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.*;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
public class Database {

    private static final String URL = "jdbc:sqlite:trading.db";

    @PostConstruct
    public void init() {
        try (Connection conn = connect();
             Statement stmt = conn.createStatement()) {

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS signals (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    symbol TEXT,
                    binance_price REAL,
                    whitebit_price REAL,
                    diff_percent REAL,
                    direction TEXT,
                    created_at TEXT
                )
            """);

            stmt.execute("""
                CREATE TABLE IF NOT EXISTS trades (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    symbol TEXT,
                    entry_price REAL,
                    exit_price REAL,
                    capital REAL,
                    pnl REAL,
                    pnl_percent REAL,
                    commission REAL,
                    created_at TEXT,
                    closed_at TEXT
                )
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS positions (
                            symbol        TEXT PRIMARY KEY,
                            avg_entry     REAL,
                            coins_amount  REAL,
                            used_capital  REAL,
                            sma_short     REAL,
                            sma_long      REAL,
                            peak_price    REAL,
                            entry_count   INTEGER,
                            open_time     INTEGER
                        )
            """);
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS balances (
                            symbol  TEXT PRIMARY KEY,
                            balance REAL
                        );
            """);

            log.info("Database initialized");

        } catch (SQLException e) {
            log.error("DB init error", e);
        }
    }

    public Connection connect() throws SQLException {
        return DriverManager.getConnection(URL);
    }

    public void saveSignal(String symbol, double binancePrice,
                           double whitebitPrice, double diffPercent,
                           String direction) {
        String sql = """
            INSERT INTO signals
            (symbol, binance_price, whitebit_price, diff_percent, direction, created_at)
            VALUES (?, ?, ?, ?, ?, datetime('now'))
        """;
        try (Connection conn = connect();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, symbol);
            ps.setDouble(2, binancePrice);
            ps.setDouble(3, whitebitPrice);
            ps.setDouble(4, diffPercent);
            ps.setString(5, direction);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("saveSignal error", e);
        }
    }

    public void saveTrade(String symbol, double entryPrice, double exitPrice,
                          double capital, double pnl, double pnlPercent,
                          double commission) {
        String sql = """
            INSERT INTO trades
            (symbol, entry_price, exit_price, capital, pnl, pnl_percent,
             commission, created_at, closed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, datetime('now'), datetime('now'))
        """;
        try (Connection conn = connect();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, symbol);
            ps.setDouble(2, entryPrice);
            ps.setDouble(3, exitPrice);
            ps.setDouble(4, capital);
            ps.setDouble(5, pnl);
            ps.setDouble(6, pnlPercent);
            ps.setDouble(7, commission);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("saveTrade error", e);
        }
    }

    public void savePosition(String symbol, Position pos, long openTime) {
        String sql = """
        INSERT OR REPLACE INTO positions
        (symbol, avg_entry, coins_amount, used_capital,
         sma_short, sma_long, peak_price, entry_count, open_time)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    """;
        try (Connection conn = connect()) {
            PreparedStatement ps = conn.prepareStatement(sql);
            ps.setString(1, symbol);
            ps.setDouble(2, pos.avgEntryPrice.doubleValue());
            ps.setDouble(3, pos.coinsAmount.doubleValue());
            ps.setDouble(4, pos.usedCapital.doubleValue());
            ps.setDouble(5, pos.smaShortAtEntry.doubleValue());
            ps.setDouble(6, pos.smaLongAtEntry.doubleValue());
            ps.setDouble(7, pos.peakPrice.doubleValue());
            ps.setInt(8, pos.entryCount);
            ps.setLong(9, openTime);
            ps.executeUpdate();
        } catch (Exception e) {
            log.error("savePosition error", e);
        }
    }

    public void deletePosition(String symbol) {
        try (Connection conn = connect()) {
            PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM positions WHERE symbol = ?");
            ps.setString(1, symbol);
            ps.executeUpdate();
        } catch (Exception e) {
            log.error("deletePosition error", e);
        }
    }

    public Map<String, double[]> loadPositions() {
        Map<String, double[]> result = new LinkedHashMap<>();
        try (Connection conn = connect()) {
            PreparedStatement ps = conn.prepareStatement("SELECT * FROM positions");
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                result.put(rs.getString("symbol"), new double[]{
                        rs.getDouble("avg_entry"),
                        rs.getDouble("coins_amount"),
                        rs.getDouble("used_capital"),
                        rs.getDouble("sma_short"),
                        rs.getDouble("sma_long"),
                        rs.getDouble("peak_price"),
                        rs.getInt("entry_count"),
                        rs.getLong("open_time")
                });
            }
        } catch (Exception e) {
            log.error("loadPositions error", e);
        }
        return result;
    }

    public void saveBalance(String symbol, BigDecimal balance) {
        try (Connection conn = connect()) {
            PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR REPLACE INTO balances (symbol, balance) VALUES (?, ?)");
            ps.setString(1, symbol);
            ps.setDouble(2, balance.doubleValue());
            ps.executeUpdate();
        } catch (Exception e) {
            log.error("saveBalance error", e);
        }
    }

    public Map<String, BigDecimal> loadBalances() {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        try (Connection conn = connect()) {
            PreparedStatement ps = conn.prepareStatement("SELECT * FROM balances");
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                result.put(rs.getString("symbol"),
                        BigDecimal.valueOf(rs.getDouble("balance")));
            }
        } catch (Exception e) {
            log.error("loadBalances error", e);
        }
        return result;
    }
}
