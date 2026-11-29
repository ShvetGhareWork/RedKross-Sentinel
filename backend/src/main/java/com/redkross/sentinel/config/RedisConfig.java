package com.redkross.sentinel.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedisConfig {

    @Value("${sentinel.redis.host:localhost}")
    private String redisHost;

    @Value("${sentinel.redis.port:6379}")
    private int redisPort;

    @Value("${sentinel.redis.password:}")
    private String redisPassword;

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "spring.data.redis.enabled", havingValue = "true", matchIfMissing = true)
    public RedissonClient redissonClient() {
        Config config = new Config();
        String address = "redis://" + redisHost + ":" + redisPort;
        var singleServerConfig = config.useSingleServer()
                .setAddress(address)
                .setConnectionMinimumIdleSize(2)
                .setConnectionPoolSize(10)
                .setTimeout(3000)
                .setConnectTimeout(3000);

        if (redisPassword != null && !redisPassword.trim().isEmpty()) {
            singleServerConfig.setPassword(redisPassword.trim());
        }

        return Redisson.create(config);
    }
}
