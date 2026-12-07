package com.offlineupi.settlement.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.offlineupi.common.crypto.Keys;
import com.offlineupi.common.model.IngestedPacket;
import com.offlineupi.common.model.MeshPacket;
import com.offlineupi.common.model.SignedVoucher;
import com.offlineupi.common.model.Topics;
import com.offlineupi.common.protocol.DeviceRequests;
import com.offlineupi.common.protocol.PaymentPackets;
import com.offlineupi.settlement.account.AccountService;
import com.offlineupi.settlement.device.DeviceService;
import com.offlineupi.settlement.domain.Device;
import com.offlineupi.settlement.domain.DeviceRepository;
import com.offlineupi.settlement.domain.FraudAlertRepository;
import com.offlineupi.settlement.domain.KeyPurpose;
import com.offlineupi.settlement.domain.OfflinePaymentRepository;
import com.offlineupi.settlement.domain.ServerKey;
import com.offlineupi.settlement.keys.KeyService;
import com.offlineupi.settlement.ledger.ReconciliationService;
import com.offlineupi.settlement.settlement.SettlementResult;
import com.offlineupi.settlement.settlement.SettlementService;
import com.offlineupi.settlement.voucher.VoucherService;
import java.security.KeyPair;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.ActiveProfiles;

/**
 * One shared Spring context for all integration tests: H2 in PostgreSQL mode plus an in-JVM Kafka broker,
 * so the suite runs without Docker. Every test ends by proving the ledger still reconciles.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(partitions = 1, topics = {Topics.PACKETS_INGESTED, Topics.PACKETS_DLT, Topics.SETTLEMENT_EVENTS})
@Import(TestClockConfig.class)
public abstract class IntegrationTestBase {

    @Autowired
    protected AccountService accounts;
    @Autowired
    protected DeviceService devices;
    @Autowired
    protected VoucherService vouchers;
    @Autowired
    protected SettlementService settlement;
    @Autowired
    protected KeyService keys;
    @Autowired
    protected ReconciliationService reconciliation;
    @Autowired
    protected OfflinePaymentRepository payments;
    @Autowired
    protected DeviceRepository deviceRepository;
    @Autowired
    protected FraudAlertRepository fraudAlerts;
    @Autowired
    protected MutableClock clock;

    @AfterEach
    void ledgerStillReconciles() {
        assertThat(reconciliation.run().mismatches()).isEmpty();
    }

    protected String uniqueVpa(String name) {
        return name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@upi";
    }

    protected String merchant(String name) {
        String vpa = uniqueVpa(name);
        accounts.open(vpa, name, 0);
        return vpa;
    }

    protected TestPhone phone(String name, long depositPaise, long voucherPaise) {
        String vpa = uniqueVpa(name);
        accounts.open(vpa, name, depositPaise);
        KeyPair deviceKeys = Keys.generateEd25519();
        Device device = devices.register(vpa, Keys.encode(deviceKeys.getPublic()));
        TestPhone phone = new TestPhone(vpa, device.getId(), deviceKeys, serverPacketKey(), clock);
        if (voucherPaise > 0) {
            phone.useVoucher(loadVoucher(phone, voucherPaise));
        }
        return phone;
    }

    protected SignedVoucher loadVoucher(TestPhone phone, long amountPaise) {
        clock.advance(Duration.ofMillis(1));
        long timestamp = clock.millis();
        String signature = DeviceRequests.signLoadVoucher(phone.privateKey(), phone.deviceId(), amountPaise,
                timestamp);
        return vouchers.issue(phone.deviceId(), amountPaise, timestamp, signature);
    }

    protected TestPhone.ServerKeyRef serverPacketKey() {
        ServerKey key = keys.active(KeyPurpose.PACKET_ENCRYPTION);
        return new TestPhone.ServerKeyRef(key.getKeyId(), Keys.publicKey(Keys.RSA, key.getPublicKey()));
    }

    protected IngestedPacket viaBridge(MeshPacket packet, String bridgeId) {
        return new IngestedPacket(PaymentPackets.packetHash(packet), bridgeId, 3, clock.millis(), packet);
    }

    protected SettlementResult settle(MeshPacket packet) {
        return settlement.settle(viaBridge(packet, "bridge-test"));
    }

    protected AccountService.Balances balances(String vpa) {
        return accounts.balances(vpa);
    }
}
