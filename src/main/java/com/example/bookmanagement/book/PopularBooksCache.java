package com.example.bookmanagement.book;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class PopularBooksCache {

    public static final String CACHE_NAME = "popularBooks";

    private final CacheManager cacheManager;

    public PopularBooksCache(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    public void evictAfterCommit() {
        Runnable evict = () -> {
            Cache cache = cacheManager.getCache(CACHE_NAME);
            if (cache != null) cache.clear();
        };

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict.run();
                }
            });
        } else {
            evict.run();
        }
    }
}
