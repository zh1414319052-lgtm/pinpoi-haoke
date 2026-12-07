package io.github.fvasco.pinpoi.updates;

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.bouncycastle.util.encoders.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Verifies exact Haoke v2 Android Ed25519 wire contract for PinPoi:
 * 1. Real server-generated Android v2 fixtures (none, published, withdrawn),
 * 2. PinPoi identity/cert/compatibility/rollback/tamper envelopes,
 * 3. HaokeUpdateClient debounce, single-ack, 24h snooze, ignore, manual bypass, and fail-closed storage.
 */
public class HaokeUpdateTest {

    private static final long FIXTURE_NOW = 1791158400000L; // 2026-10-05T00:00:00.000Z
    private static final String FIXTURE_KEY_ID = "haoke-v2-isolated-test";
    private static final String FIXTURE_PUB_B64 = "8K/areUIrRnmHuxk/2IV6E2F714KSsrFl5r71luewbc=";
    private static final String FIXTURE_CERT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private static final String FIXTURE_NONE_JSON =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IkFuZHJvaWQiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYW5kcm9pZCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MCwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJub25lIiwicmVsZWFzZSI6bnVsbH0=\","
            + "\"signature\":\"xpwkdRUWpwBWHHIij1SeX0RcQruAEQOw/tB9z4b9AnhG8Bj2hD4O86J2fMV3I3L/mVZ/CNZzeTs5vAm+xF52AA==\"}";

    private static final String FIXTURE_PUBLISHED_JSON =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IkFuZHJvaWQiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYW5kcm9pZCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MSwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJwdWJsaXNoZWQiLCJyZWxlYXNlIjp7InJlbGVhc2VJZCI6InJlbGVhc2UtMSIsInNvZnR3YXJlSWQiOiJ2Mi1tdXVxYnJ3Zy1wcm9kdWN0IiwidmVyc2lvbkNvZGUiOjEwLCJ2ZXJzaW9uTmFtZSI6IjEuMCIsInB1Ymxpc2hlZEF0IjoiMjAyNi0xMC0wNVQwMDowMDowMC4wMDBaIiwibm90ZXMiOnsiemgiOiLpmpTnprvmtYvor5XniYjmnKwiLCJlbiI6Iklzb2xhdGVkIHRlc3QgcmVsZWFzZSJ9LCJwYWdlVXJsIjoiaHR0cHM6Ly9oYW9rZS5vcmcvc29mdHdhcmUvdjItbXV1cWJyd2ctcHJvZHVjdC9yZWxlYXNlcy92Mi9BbmRyb2lkL3N0YWJsZS9yZWxlYXNlLTEiLCJhcnRpZmFjdCI6eyJkaXN0cmlidXRpb24iOiJkaXJlY3QiLCJzaGEyNTYiOiJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiIiwic2l6ZUJ5dGVzIjoxMjM0NTYsIm1pbk9TIjoiMjMiLCJhcmNoaXRlY3R1cmVzIjpbImFybTY0LXY4YSJdLCJhY3Rpb25VcmwiOiJodHRwczovL2hhb2tlLm9yZy9hcGkvY2xpZW50LXVwZGF0ZXMvdjIvcmVsZWFzZXMvdjItbXV1cWJyd2ctcHJvZHVjdC9BbmRyb2lkL3N0YWJsZS9yZWxlYXNlLTEvZG93bmxvYWQifX19\","
            + "\"signature\":\"vVmJDWXjbDwGW5hbh1F9/B8NHnDnp3b+V4KvahONou0ulCb5E+jPiXbzAj8+yqsKkNiAMdRD+wBq/OeYuC8HAQ==\"}";

    private static final String FIXTURE_WITHDRAWN_JSON =
            "{\"algorithm\":\"Ed25519\",\"keyId\":\"haoke-v2-isolated-test\","
            + "\"payload\":\"eyJzY2hlbWFWZXJzaW9uIjoyLCJwbGF0Zm9ybSI6IkFuZHJvaWQiLCJzb2Z0d2FyZUlkIjoidjItbXV1cWJyd2ctcHJvZHVjdCIsImFwcGxpY2F0aW9uSWQiOiJvcmcuaGFva2UudjJtdXVxYnJ3ZyIsImNoYW5uZWwiOiJzdGFibGUiLCJpZGVudGl0eSI6eyJraW5kIjoiYW5kcm9pZCIsImNlcnRpZmljYXRlU2hhMjU2IjoiYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYSJ9LCJyZXZpc2lvbiI6MiwiaXNzdWVkQXQiOiIyMDI2LTEwLTA1VDAwOjAwOjAwLjAwMFoiLCJleHBpcmVzQXQiOiIyMDI2LTEwLTA2VDAwOjAwOjAwLjAwMFoiLCJzdGF0dXMiOiJ3aXRoZHJhd24iLCJyZWxlYXNlIjpudWxsfQ==\","
            + "\"signature\":\"G6oI3UXXdFllIK+Q2OiaAM/BJjsnvIm7MR48cxzEl+K6LYmIgXXv201+Mxh6wEsB779WrXrf/iJQI+SJ24msAA==\"}";

    private static final String PINPOI_CERT = "8164c43588816f9e161df4d75d43f2a35fa4626799dc4e89558234513240decd";
    private static final String TEST_ARTIFACT_SHA = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";

    private static HaokeUpdateVerifier.Config fixtureConfig() {
        return new HaokeUpdateVerifier.Config(
                "v2-muuqbrwg-product",
                "org.haoke.v2muuqbrwg",
                "stable",
                FIXTURE_CERT,
                Collections.singletonMap(FIXTURE_KEY_ID, FIXTURE_PUB_B64)
        );
    }

    private static byte[] signEnvelope(Ed25519PrivateKeyParameters priv, String keyId, JSONObject payload) throws Exception {
        byte[] payloadBytes = payload.toString().getBytes(StandardCharsets.UTF_8);
        Ed25519Signer signer = new Ed25519Signer();
        signer.init(true, priv);
        signer.update(payloadBytes, 0, payloadBytes.length);
        byte[] sig = signer.generateSignature();

        JSONObject env = new JSONObject();
        env.put("algorithm", "Ed25519");
        env.put("keyId", keyId);
        env.put("payload", Base64.toBase64String(payloadBytes));
        env.put("signature", Base64.toBase64String(sig));
        return env.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static JSONObject pinpoiPublishedPayload(
            long revision,
            long versionCode,
            String versionName,
            String issuedAt,
            String expiresAt,
            String minOs,
            String... abis
    ) throws Exception {
        JSONObject identity = new JSONObject()
                .put("kind", "android")
                .put("certificateSha256", PINPOI_CERT);

        JSONArray abiArr = new JSONArray();
        for (String a : abis) abiArr.put(a);

        String releaseId = "android-build-" + versionCode;
        JSONObject artifact = new JSONObject()
                .put("distribution", "direct")
                .put("sha256", TEST_ARTIFACT_SHA)
                .put("sizeBytes", 5800000L)
                .put("minOS", minOs)
                .put("architectures", abiArr)
                .put("actionUrl", "https://haoke.org/api/client-updates/v2/releases/27b8f1dc3380aa19/Android/stable/" + releaseId + "/download");

        JSONObject release = new JSONObject()
                .put("releaseId", releaseId)
                .put("softwareId", "27b8f1dc3380aa19")
                .put("versionCode", versionCode)
                .put("versionName", versionName)
                .put("publishedAt", "2026-12-08T06:00:00.000Z")
                .put("notes", new JSONObject().put("zh", "地图抽屉新界面与国内坐标纠偏").put("en", "Map-first sheet UI and CN coordinate alignment"))
                .put("pageUrl", "https://haoke.org/software/27b8f1dc3380aa19/releases/v2/Android/stable/" + releaseId)
                .put("artifact", artifact);

        return new JSONObject()
                .put("schemaVersion", 2)
                .put("platform", "Android")
                .put("softwareId", "27b8f1dc3380aa19")
                .put("applicationId", "io.github.fvasco.pinpoi")
                .put("channel", "stable")
                .put("identity", identity)
                .put("revision", revision)
                .put("issuedAt", issuedAt)
                .put("expiresAt", expiresAt)
                .put("status", "published")
                .put("release", release);
    }

    private static void expectFailure(String expectedCode, ThrowingRunnable r) {
        try {
            r.run();
            fail("Expected HaokeUpdateVerifier.Failure(" + expectedCode + ")");
        } catch (HaokeUpdateVerifier.Failure ex) {
            assertEquals(expectedCode, ex.code);
        } catch (Exception ex) {
            fail("Unexpected exception: " + ex);
        }
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    public void verifiesRealServerAndroidFixturesLifecycle() throws Exception {
        HaokeUpdateVerifier.Config cfg = fixtureConfig();
        HaokeUpdateVerifier.Device dev = new HaokeUpdateVerifier.Device(5, 35, "arm64-v8a");

        HaokeUpdateVerifier.Receipt r0 = HaokeUpdateVerifier.verify(
                FIXTURE_NONE_JSON.getBytes(StandardCharsets.UTF_8), cfg, dev, null, FIXTURE_NOW + 1000L);
        assertEquals("none", r0.availability);
        assertNull(r0.release);
        assertEquals(0L, r0.checkpoint.revision);

        HaokeUpdateVerifier.Receipt r1 = HaokeUpdateVerifier.verify(
                FIXTURE_PUBLISHED_JSON.getBytes(StandardCharsets.UTF_8), cfg, dev, r0.checkpoint, FIXTURE_NOW + 2000L);
        assertEquals("available", r1.availability);
        assertNotNull(r1.release);
        assertEquals(10L, r1.release.versionCode);
        assertEquals("隔离测试版本", r1.release.notesZh);
        assertEquals("Isolated test release", r1.release.notesEn);
        assertEquals(1L, r1.checkpoint.revision);
        assertEquals(10L, r1.checkpoint.maxVersionCode);

        HaokeUpdateVerifier.Receipt r2 = HaokeUpdateVerifier.verify(
                FIXTURE_WITHDRAWN_JSON.getBytes(StandardCharsets.UTF_8), cfg, dev, r1.checkpoint, FIXTURE_NOW + 3000L);
        assertEquals("withdrawn", r2.availability);
        assertNull(r2.release);
        assertEquals(2L, r2.checkpoint.revision);
        assertEquals(10L, r2.checkpoint.maxVersionCode);

        expectFailure("REVISION_ROLLBACK", () ->
                HaokeUpdateVerifier.verify(
                        FIXTURE_PUBLISHED_JSON.getBytes(StandardCharsets.UTF_8), cfg, dev, r2.checkpoint, FIXTURE_NOW + 4000L));
    }

    @Test
    public void rejectsTamperedSignatureAndIdentityMismatch() throws Exception {
        HaokeUpdateVerifier.Config cfg = fixtureConfig();
        HaokeUpdateVerifier.Device dev = new HaokeUpdateVerifier.Device(5, 35, "arm64-v8a");

        String badSig = FIXTURE_PUBLISHED_JSON.replace("vVmJDWX", "vVmJDWY");
        expectFailure("INVALID_SIGNATURE", () ->
                HaokeUpdateVerifier.verify(badSig.getBytes(StandardCharsets.UTF_8), cfg, dev, null, FIXTURE_NOW + 1000L));

        HaokeUpdateVerifier.Config wrongCert = new HaokeUpdateVerifier.Config(
                "v2-muuqbrwg-product", "org.haoke.v2muuqbrwg", "stable", PINPOI_CERT,
                Collections.singletonMap(FIXTURE_KEY_ID, FIXTURE_PUB_B64));
        expectFailure("IDENTITY_MISMATCH", () ->
                HaokeUpdateVerifier.verify(FIXTURE_PUBLISHED_JSON.getBytes(StandardCharsets.UTF_8), wrongCert, dev, null, FIXTURE_NOW + 1000L));

        expectFailure("EXPIRED_OR_FUTURE", () ->
                HaokeUpdateVerifier.verify(FIXTURE_PUBLISHED_JSON.getBytes(StandardCharsets.UTF_8), cfg, dev, null, FIXTURE_NOW + 2 * HaokeUpdateVerifier.DAY_MS));
    }

    @Test
    public void checksDeviceCompatibilityAndSameRevisionResigning() throws Exception {
        Ed25519PrivateKeyParameters priv = new Ed25519PrivateKeyParameters(new SecureRandom());
        String pubB64 = Base64.toBase64String(priv.generatePublicKey().getEncoded());
        HaokeUpdateVerifier.Config cfg = new HaokeUpdateVerifier.Config(
                "27b8f1dc3380aa19",
                "io.github.fvasco.pinpoi",
                "stable",
                PINPOI_CERT,
                Collections.singletonMap(HaokeUpdateConfig.TRUSTED_KEY_ID, pubB64)
        );
        long now = HaokeUpdateVerifier.time("2026-12-08T07:00:00.000Z");

        JSONObject p1 = pinpoiPublishedPayload(1, 100, "1.11.3-haoke.4",
                "2026-12-08T06:00:00.000Z", "2026-12-09T06:00:00.000Z", "29", "arm64-v8a", "armeabi-v7a");
        byte[] env1 = signEnvelope(priv, HaokeUpdateConfig.TRUSTED_KEY_ID, p1);

        HaokeUpdateVerifier.Receipt r1 = HaokeUpdateVerifier.verify(
                env1, cfg, new HaokeUpdateVerifier.Device(99, 35, "arm64-v8a"), null, now);
        assertEquals("available", r1.availability);

        HaokeUpdateVerifier.Receipt rCur = HaokeUpdateVerifier.verify(
                env1, cfg, new HaokeUpdateVerifier.Device(100, 35, "arm64-v8a"), null, now);
        assertEquals("current", rCur.availability);

        HaokeUpdateVerifier.Receipt rSdk = HaokeUpdateVerifier.verify(
                env1, cfg, new HaokeUpdateVerifier.Device(99, 28, "arm64-v8a"), null, now);
        assertEquals("incompatible", rSdk.availability);

        JSONObject p1Resigned = pinpoiPublishedPayload(1, 100, "1.11.3-haoke.4",
                "2026-12-08T06:30:00.000Z", "2026-12-09T06:30:00.000Z", "29", "arm64-v8a", "armeabi-v7a");
        byte[] env1Resigned = signEnvelope(priv, HaokeUpdateConfig.TRUSTED_KEY_ID, p1Resigned);
        HaokeUpdateVerifier.Receipt rResigned = HaokeUpdateVerifier.verify(
                env1Resigned, cfg, new HaokeUpdateVerifier.Device(99, 35, "arm64-v8a"), r1.checkpoint, now);
        assertEquals("available", rResigned.availability);

        JSONObject p1Altered = pinpoiPublishedPayload(1, 100, "1.11.3-tampered",
                "2026-12-08T06:30:00.000Z", "2026-12-09T06:30:00.000Z", "29", "arm64-v8a", "armeabi-v7a");
        byte[] env1Altered = signEnvelope(priv, HaokeUpdateConfig.TRUSTED_KEY_ID, p1Altered);
        expectFailure("REVISION_CONTENT_CHANGED", () ->
                HaokeUpdateVerifier.verify(env1Altered, cfg, new HaokeUpdateVerifier.Device(99, 35, "arm64-v8a"), r1.checkpoint, now));
    }

    @Test
    public void enforcesClientDebounceSingleAckLaterIgnoreAndFailClosedStorage() throws Exception {
        Ed25519PrivateKeyParameters priv = new Ed25519PrivateKeyParameters(new SecureRandom());
        String pubB64 = Base64.toBase64String(priv.generatePublicKey().getEncoded());
        HaokeUpdateVerifier.Config cfg = new HaokeUpdateVerifier.Config(
                "27b8f1dc3380aa19",
                "io.github.fvasco.pinpoi",
                "stable",
                PINPOI_CERT,
                Collections.singletonMap(HaokeUpdateConfig.TRUSTED_KEY_ID, pubB64)
        );
        HaokeUpdateVerifier.Device dev = new HaokeUpdateVerifier.Device(99, 35, "arm64-v8a");
        long t0 = HaokeUpdateVerifier.time("2026-12-08T07:00:00.000Z");
        AtomicLong clock = new AtomicLong(t0);

        byte[] env = signEnvelope(priv, HaokeUpdateConfig.TRUSTED_KEY_ID,
                pinpoiPublishedPayload(1, 100, "1.11.3-haoke.4",
                        "2026-12-08T06:00:00.000Z", "2026-12-09T23:00:00.000Z", "29", "arm64-v8a"));

        AtomicReference<String> persisted = new AtomicReference<>(null);
        AtomicBoolean failWrites = new AtomicBoolean(false);
        HaokeUpdateClient.Store memStore = new HaokeUpdateClient.Store() {
            @Override public String read() { return persisted.get(); }
            @Override public boolean write(String json) {
                if (failWrites.get()) return false;
                persisted.set(json);
                return true;
            }
        };
        HaokeUpdateClient.Fetcher fetcher = new HaokeUpdateClient.Fetcher() {
            @Override public byte[] fetch(long generation) { return env; }
            @Override public void cancel() {}
        };

        HaokeUpdateClient client = new HaokeUpdateClient(cfg, dev, memStore, fetcher, clock::get);
        client.setAllowed(true);

        HaokeUpdateClient.Result r1 = client.check(false);
        assertEquals("available", r1.kind);
        assertNotNull(r1.release);

        clock.set(t0 + 10_000L);
        HaokeUpdateClient.Result rThrottled = client.check(false);
        assertEquals("throttled", rThrottled.kind);
        assertEquals(50_000L, rThrottled.retryAfterMs);

        HaokeUpdateClient.Result rManual = client.check(true);
        assertEquals("available", rManual.kind);

        AtomicInteger showCount = new AtomicInteger(0);
        assertTrue(client.present(showCount::incrementAndGet, true));
        assertEquals(1, showCount.get());
        assertNotNull(client.pageUrlFromUserGesture());

        clock.set(t0 + 75_000L);
        HaokeUpdateClient.Result rSuppressed = client.check(false);
        assertEquals("suppressed", rSuppressed.kind);

        HaokeUpdateClient.Result rManual2 = client.check(true);
        assertEquals("available", rManual2.kind);
        assertTrue(client.later());

        clock.set(t0 + 100_000L + HaokeUpdateVerifier.DAY_MS + 61_000L);
        byte[] envDay2 = signEnvelope(priv, HaokeUpdateConfig.TRUSTED_KEY_ID,
                pinpoiPublishedPayload(1, 100, "1.11.3-haoke.4",
                        "2026-12-09T06:00:00.000Z", "2026-12-10T23:00:00.000Z", "29", "arm64-v8a"));
        HaokeUpdateClient clientDay2 = new HaokeUpdateClient(cfg, dev, memStore, new HaokeUpdateClient.Fetcher() {
            @Override public byte[] fetch(long g) { return envDay2; }
            @Override public void cancel() {}
        }, clock::get);
        clientDay2.setAllowed(true);
        assertEquals("available", clientDay2.check(false).kind);

        assertTrue(clientDay2.ignore());
        clock.addAndGet(120_000L);
        assertEquals("suppressed", clientDay2.check(false).kind);
        assertEquals("available", clientDay2.check(true).kind);

        failWrites.set(true);
        HaokeUpdateClient.Result rFail = clientDay2.check(true);
        assertEquals("error", rFail.kind);
        assertEquals("STORAGE_UNAVAILABLE", rFail.errorCode);
        assertFalse(clientDay2.present(showCount::incrementAndGet, true));
    }
}
