package com.example.bookmanagement.book;

import java.util.List;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class PopularBooksCache {

    private static final Logger log = LoggerFactory.getLogger(PopularBooksCache.class);
    public static final String CACHE_NAME = "popularBooks";

    private final CacheManager cacheManager;

    public PopularBooksCache(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    public List<PopularBookResponse> getOrLoad(Supplier<List<PopularBookResponse>> loader) {
        Cache cache;
        try {
            cache = cacheManager.getCache(CACHE_NAME);
            if (cache == null) {
                return loader.get();
            }
            Cache.ValueWrapper cachedValue = cache.get("top10");
            @SuppressWarnings("unchecked")
            List<PopularBookResponse> cached = cachedValue == null
                    ? null
                    : (List<PopularBookResponse>) cachedValue.get();
            if (cached != null) {
                return cached;
            }
        } catch (RuntimeException exception) {
            log.warn("Redis 缓存读取失败，热门图书改为查询数据库", exception);
            return loader.get();
        }

        List<PopularBookResponse> result = loader.get();
        try {
            cache.put("top10", result);
        } catch (RuntimeException exception) {
            log.warn("Redis 缓存写入失败，返回数据库查询结果", exception);
        }
        return result;
    }

    public void evictAfterCommit() {
        Runnable evict = () -> {
            try {
                Cache cache = cacheManager.getCache(CACHE_NAME);
                if (cache != null) cache.clear();
            } catch (RuntimeException exception) {
                log.warn("Redis 缓存清理失败；后续热门图书请求将回源数据库", exception);
            }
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
