package com.altbank.config;

import com.altbank.transaction.BoundedWorkerPool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WorkerPoolConfig {

    /** Pool used by the REST API. Size must stay <= the Hikari pool size (one connection per in-flight transaction). */
    @Bean(destroyMethod = "close")
    public BoundedWorkerPool transactionWorkerPool(AltBankProperties props) {
        return new BoundedWorkerPool("alt-txn-worker", props.worker().poolSize(), props.worker().queueCapacity(), false);
    }
}
