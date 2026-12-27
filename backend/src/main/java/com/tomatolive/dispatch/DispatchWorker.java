package com.tomatolive.dispatch;

import com.tomatolive.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.util.List;

/**
 * Asynchronous background worker consuming the PostgreSQL durable outbox queue.
 * Rider assignment NEVER executes inside the order status HTTP request thread.
 */
@Component
public class DispatchWorker {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);
    private final String workerId = "worker-" + ManagementFactory.getRuntimeMXBean().getName();
    private final DispatchEngineService engineService;
    private final AppProperties props;

    public DispatchWorker(DispatchEngineService engineService, AppProperties props) {
        this.engineService = engineService;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${app.dispatch.poll-interval-ms:400}")
    public void pollAndDispatch() {
        if (!props.dispatch().enabled()) {
            return;
        }
        try {
            List<String> jobIds = engineService.claimJobIds(workerId, props.dispatch().batchSize());
            for (String jobId : jobIds) {
                try {
                    engineService.processJob(jobId);
                } catch (Exception ex) {
                    log.error("Error processing dispatch job {}: {}", jobId, ex.getMessage(), ex);
                }
            }
        } catch (Exception ex) {
            log.debug("Dispatch worker poll failed: {}", ex.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${app.dispatch.expiry-sweep-interval-ms:1500}")
    public void sweepExpiredOffers() {
        if (!props.dispatch().enabled()) {
            return;
        }
        try {
            int expired = engineService.expireOffersAndRequeue();
            if (expired > 0) {
                log.info("Swept {} expired dispatch offers and re-queued eligible orders.", expired);
            }
        } catch (Exception ex) {
            log.debug("Offer expiry sweep failed: {}", ex.getMessage());
        }
    }

    @Scheduled(fixedDelay = 30_000L)
    public void recoverStale() {
        if (!props.dispatch().enabled()) {
            return;
        }
        try {
            int recovered = engineService.recoverStaleJobs();
            if (recovered > 0) {
                log.warn("Recovered {} stale dispatch jobs.", recovered);
            }
        } catch (Exception ex) {
            log.debug("Stale job recovery failed: {}", ex.getMessage());
        }
    }
}
