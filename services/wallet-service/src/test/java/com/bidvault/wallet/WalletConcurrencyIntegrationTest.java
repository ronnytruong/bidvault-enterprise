package com.bidvault.wallet;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.proto.wallet.v1.CancelHoldStatus;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.wallet.model.dto.ReconciliationReportResponse;
import com.bidvault.wallet.model.dto.WalletBalanceResponse;
import com.bidvault.wallet.model.entity.SystemWalletIds;
import com.bidvault.wallet.repository.OutboxEventRepository;
import com.bidvault.wallet.service.ReconciliationService;
import com.bidvault.wallet.service.WalletCommandService;
import com.bidvault.wallet.service.WalletQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "grpc.server.port=0",
                "spring.datasource.hikari.maximum-pool-size=30"
        }
)
@Testcontainers(disabledWithoutDocker = true)
class WalletConcurrencyIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Autowired
    private WalletCommandService commandService;

    @Autowired
    private WalletQueryService queryService;

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void hundredConcurrentThreadsMaintainBalanceAndReconciliationInvariants() throws Exception {
        UUID hotUserId = UUID.randomUUID();
        int initialDepositThreads = 50;
        BigDecimal perDeposit = new BigDecimal("10000.0000");

        runConcurrently(initialDepositThreads, i -> {
            commandService.deposit(hotUserId, perDeposit, "conc-dep-" + hotUserId + "-" + i);
            return null;
        });

        WalletBalanceResponse afterDeposits = queryService.getBalance(hotUserId);
        assertThat(afterDeposits.availableBalance()).isEqualByComparingTo("500000.0000");

        // 100 concurrent HoldFunds attempts across distinct auctions on a 500,000 balance wallet
        // requesting 10,000 each -> exactly 50 must succeed, 50 must get INSUFFICIENT_FUNDS.
        int holdThreads = 100;
        AtomicInteger succeededHolds = new AtomicInteger();
        AtomicInteger insufficientHolds = new AtomicInteger();

        runConcurrently(holdThreads, i -> {
            UUID auctionId = UUID.randomUUID();
            var result = commandService.holdFunds(
                    hotUserId, auctionId, new BigDecimal("10000.0000"), "conc-hold-" + hotUserId + "-" + i);
            if (result.status() == HoldStatus.HOLD_SUCCESS) {
                succeededHolds.incrementAndGet();
            } else if (result.status() == HoldStatus.INSUFFICIENT_FUNDS) {
                insufficientHolds.incrementAndGet();
            }
            return null;
        });

        assertThat(succeededHolds.get()).isEqualTo(50);
        assertThat(insufficientHolds.get()).isEqualTo(50);

        WalletBalanceResponse afterHolds = queryService.getBalance(hotUserId);
        assertThat(afterHolds.availableBalance()).isEqualByComparingTo("0.0000");
        assertThat(afterHolds.frozenBalance()).isEqualByComparingTo("500000.0000");

        ReconciliationReportResponse report = reconciliationService.verifyInvariants();
        assertThat(report.balanced()).isTrue();
        assertThat(report.negativeAvailableCount()).isZero();
        assertThat(report.invalidFrozenCount()).isZero();
        assertThat(report.bucketLedgerMismatchCount()).isZero();
        assertThat(report.globalCreditMinusDebit()).isEqualByComparingTo("0.0000");
        assertThat(report.totalFrozenWallets()).isEqualByComparingTo(report.totalActiveHeldAmount());
    }

    @Test
    void fullAuctionSettlementAndPayoutPassesHttpReconciliationEndpoint() {
        UUID winnerId = UUID.randomUUID();
        UUID loserId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        commandService.deposit(winnerId, new BigDecimal("20000000"), "e2e-dep-win");
        commandService.deposit(loserId, new BigDecimal("12000000"), "e2e-dep-lose");

        var w1 = commandService.holdFunds(winnerId, auctionId, new BigDecimal("10000000"), "e2e-hold-w1");
        assertThat(w1.status()).isEqualTo(HoldStatus.HOLD_SUCCESS);

        var w2 = commandService.holdFunds(winnerId, auctionId, new BigDecimal("15000000"), "e2e-hold-w2");
        assertThat(w2.deltaLocked()).isEqualByComparingTo("5000000.0000");

        var l1 = commandService.holdFunds(loserId, auctionId, new BigDecimal("12000000"), "e2e-hold-l1");
        assertThat(l1.status()).isEqualTo(HoldStatus.HOLD_SUCCESS);

        var released = commandService.releaseFunds(loserId, auctionId, "e2e-rel-lose");
        assertThat(released.status()).isEqualTo(CancelHoldStatus.CANCELLED);
        assertThat(released.releasedAmount()).isEqualByComparingTo("12000000.0000");

        commandService.captureAndReleaseRemainder(auctionId, winnerId, new BigDecimal("13000000"), "e2e-cap");
        commandService.payoutOrder(orderId, sellerId, new BigDecimal("13000000"), "e2e-pay");

        assertThat(queryService.getBalance(winnerId).availableBalance()).isEqualByComparingTo("7000000.0000");
        assertThat(queryService.getBalance(winnerId).frozenBalance()).isEqualByComparingTo("0.0000");
        assertThat(queryService.getBalance(sellerId).availableBalance()).isEqualByComparingTo("12350000.0000");
        assertThat(queryService.getBalance(SystemWalletIds.PLATFORM_FEE).availableBalance())
                .isEqualByComparingTo("650000.0000");
        assertThat(outboxEventRepository.findAll()).isNotEmpty();

        HttpHeaders adminHeaders = new HttpHeaders();
        adminHeaders.set(HeaderConstants.USER_ROLE, "ADMIN");
        ResponseEntity<ReconciliationReportResponse> response = restTemplate.exchange(
                "/api/v1/admin/wallets/reconciliation",
                HttpMethod.GET,
                new HttpEntity<>(adminHeaders),
                ReconciliationReportResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().balanced()).isTrue();
        assertThat(response.getBody().globalCreditMinusDebit()).isEqualByComparingTo("0.0000");
    }

    private static <T> void runConcurrently(int taskCount, IntTask<T> task) throws Exception {
        CountDownLatch ready = new CountDownLatch(taskCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>(taskCount);
        try (ExecutorService executor = Executors.newFixedThreadPool(Math.min(taskCount, 32))) {
            for (int i = 0; i < taskCount; i++) {
                final int idx = i;
                Callable<T> callable = () -> {
                    ready.countDown();
                    start.await(15, TimeUnit.SECONDS);
                    return task.run(idx);
                };
                futures.add(executor.submit(callable));
            }
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<T> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        }
    }

    @FunctionalInterface
    private interface IntTask<T> {
        T run(int index) throws Exception;
    }
}
