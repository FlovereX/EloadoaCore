package dev.eloadoa.core.paper;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.LongSupplier;

/** Bounded, main-thread, read-only price snapshots. No file reads or economy mutations. */
final class MarketCatalog {
    enum State { LOADING, READY, UNAVAILABLE }
    record Price(String material, BigDecimal unit, int stackSize, boolean stackOnly, String symbol, boolean suffix) {
        Price {
            Objects.requireNonNull(material);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(symbol);
            if (unit.signum() < 0 || stackSize < 1 || stackSize > 99) throw new IllegalArgumentException("Invalid price");
        }
        BigDecimal stack() { return unit.multiply(BigDecimal.valueOf(stackSize)); }
        String format(BigDecimal value) {
            BigDecimal exact = value.stripTrailingZeros();
            String number = exact.setScale(Math.max(2, exact.scale())).toPlainString();
            return suffix ? number + symbol : symbol + number;
        }
    }
    record Snapshot(State state, List<Price> prices) {
        Snapshot { prices = List.copyOf(prices); }
        int lastPage(int size) { return Math.max(0, (prices.size() - 1) / size); }
        List<Price> page(int index, int size) {
            int start = Math.clamp(index, 0, lastPage(size)) * size;
            return prices.subList(start, Math.min(start + size, prices.size()));
        }
    }
    @FunctionalInterface interface Source { Price quote(String material) throws Exception; }
    @FunctionalInterface interface SourceFactory { Source open() throws Exception; }

    private final List<String> materials;
    private final LongSupplier clock;
    private final SourceFactory factory;
    private final long ttlMillis;
    private Snapshot snapshot = new Snapshot(State.UNAVAILABLE, List.of());
    private long nextRefresh = Long.MIN_VALUE;
    private Source source;
    private int cursor;
    private final List<Price> building = new ArrayList<>();
    private Exception lastFailure;

    MarketCatalog(List<String> materials, LongSupplier clock, SourceFactory factory, long ttlMillis) {
        this.materials = materials.stream().distinct().sorted().toList();
        this.clock = clock; this.factory = factory; this.ttlMillis = ttlMillis;
        if (ttlMillis <= 0) throw new IllegalArgumentException("Invalid refresh interval");
    }
    Snapshot snapshot() { return snapshot; }
    boolean loading() { return source != null; }
    Exception failure() { return lastFailure; }

    void request() {
        if (loading() || clock.getAsLong() < nextRefresh) return;
        try {
            source = Objects.requireNonNull(factory.open());
            cursor = 0; building.clear(); lastFailure = null;
            snapshot = new Snapshot(State.LOADING, List.of());
        } catch (Exception e) { fail(e); }
        catch (LinkageError e) { fail(new IllegalStateException("EssentialsX API unavailable",e)); }
    }

    /** At most 48 candidates and ~2ms of work per tick (one lookup can exceed the budget). */
    boolean tick() {
        if (!loading()) return false;
        long end = System.nanoTime() + 2_000_000L;
        try {
            int scanned = 0;
            while (cursor < materials.size() && scanned++ < 48) {
                Price price = source.quote(materials.get(cursor++));
                if (price != null) building.add(price);
                if (System.nanoTime() >= end) break;
            }
            if (cursor < materials.size()) return false;
            snapshot = new Snapshot(State.READY, building);
            building.clear(); source = null; nextRefresh = clock.getAsLong() + ttlMillis;
            return true;
        } catch (Exception e) { fail(e); return true; }
        catch (LinkageError e) { fail(new IllegalStateException("EssentialsX API unavailable",e)); return true; }
    }

    void invalidate() {
        source = null; building.clear(); cursor = 0; nextRefresh = Long.MIN_VALUE;
        snapshot = new Snapshot(State.UNAVAILABLE, List.of()); lastFailure = null;
    }
    private void fail(Exception e) {
        invalidate(); lastFailure = e; nextRefresh = clock.getAsLong() + ttlMillis;
    }
}
