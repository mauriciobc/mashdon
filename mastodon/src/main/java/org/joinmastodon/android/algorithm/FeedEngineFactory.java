package org.joinmastodon.android.algorithm;

import java.util.concurrent.ConcurrentHashMap;

/** Per-account singleton for FeedEngine. Call destroy(accountID) on logout. */
public class FeedEngineFactory {

    private static final ConcurrentHashMap<String, FeedEngine> ENGINES = new ConcurrentHashMap<>();

    private FeedEngineFactory() {}

    static java.util.function.Function<String, FeedEngine> provider = id -> {
        FeedEngineImpl impl = new FeedEngineImpl(id);
        impl.initPreload();
        return impl;
    };

    /** Returns the cached engine for this account, creating one if needed. */
    public static FeedEngine getOrCreate(String accountID) {
        return ENGINES.computeIfAbsent(accountID, provider);
    }

    /**
     * Shuts down and removes the engine for a logged-out account.
     * Safe to call even if no engine was ever created.
     */
    public static void destroy(String accountID) {
        FeedEngine engine = ENGINES.remove(accountID);
        if (engine != null) engine.shutdown();
    }

    /** Testing utility to clear all instances */
    public static void clearAll() {
        ENGINES.values().forEach(FeedEngine::shutdown);
        ENGINES.clear();
    }
}
