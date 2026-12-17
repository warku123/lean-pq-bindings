package org.ethereum.leanpq;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.jna.Pointer;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LeanPqTest {
    @Test
    void signsVerifiesAndRejectsAnotherMessage() {
        byte[] message = bytes(0x42);
        byte[] other = bytes(0x43);
        try (XmssSecretKey xmss = XmssSecretKey.fromSeedPruned(bytes(1), 4, 9);
             SphincsSecretKey sphincs = SphincsSecretKey.fromSeed(bytes(2))) {
            byte[] xmssSignature = xmss.sign(message, 7);
            assertEquals(1556, xmssSignature.length);
            assertTrue(LeanPq.xmssVerify(xmss.publicKey(), message, xmssSignature));
            assertFalse(LeanPq.xmssVerify(xmss.publicKey(), other, xmssSignature));
            assertEquals(4, xmss.firstLeafIndex());
            assertEquals(9, xmss.lastLeafIndex());
            // The checked error, by its message: a caught panic is a LeanPqException too.
            for (long outside : new long[] {3, 10}) {
                assertEquals("leanXMSS leaf index " + outside + " is outside the key's range",
                    assertThrows(LeanPqException.class, () -> xmss.sign(message, outside)).getMessage());
            }
            assertEquals("leanXMSS leaf-index range from 9 to 4 is empty",
                assertThrows(LeanPqException.class, () -> XmssSecretKey.fromSeedPruned(bytes(1), 9, 4)).getMessage());
            assertThrows(IllegalArgumentException.class, () -> XmssSecretKey.fromSeedPruned(bytes(1), 0, 1L << 32));

            byte[] sphincsSignature = sphincs.sign(message);
            assertEquals(7740, sphincsSignature.length);
            assertTrue(LeanPq.sphincsVerify(sphincs.publicKey(), message, sphincsSignature));
            assertFalse(LeanPq.sphincsVerify(sphincs.publicKey(), other, sphincsSignature));
        }
    }

    @Test
    void xmssSignsAtTheLastLeafIndex() {
        byte[] message = bytes(0x42);
        long last = (1L << 32) - 1;
        try (XmssSecretKey xmss = XmssSecretKey.fromSeedPruned(bytes(1), last - 1, last)) {
            assertEquals(last - 1, xmss.firstLeafIndex());
            assertEquals(last, xmss.lastLeafIndex());
            assertTrue(LeanPq.xmssVerify(xmss.publicKey(), message, xmss.sign(message, last)));
        }
    }

    @Test
    void xmssRejectsASecretKeyOfAnotherLength() {
        // Refused before any hashing: 32 bytes would build the whole tree.
        assertEquals("leanXMSS secret key must be 32 bytes, got 31",
            assertThrows(LeanPqException.class, () -> XmssSecretKey.fromBytes(new byte[31])).getMessage());
        assertThrows(IllegalArgumentException.class, () -> XmssSecretKey.fromSeed(new byte[33]));
    }

    @Test
    void secretKeysRoundTripThroughBytes() {
        byte[] message = bytes(7);
        try (XmssSecretKey xmss = XmssSecretKey.fromSeedPruned(bytes(3), 0, 15);
             XmssSecretKey restored = XmssSecretKey.fromSeedPruned(xmss.toBytes(), 0, 15)) {
            assertArrayEquals(xmss.publicKey(), restored.publicKey());
            assertTrue(LeanPq.xmssVerify(xmss.publicKey(), message, restored.sign(message, 9)));
        }
        try (SphincsSecretKey sphincs = SphincsSecretKey.fromSeed(bytes(4));
             SphincsSecretKey restored = SphincsSecretKey.fromBytes(sphincs.toBytes())) {
            assertArrayEquals(bytes(4), sphincs.toBytes());
            assertArrayEquals(sphincs.publicKey(), restored.publicKey());
            assertTrue(LeanPq.sphincsVerify(sphincs.publicKey(), message, restored.sign(message)));
        }
    }

    @Test
    void xmssKeyLoadsFromItsTreeCache() {
        byte[] message = bytes(7);
        try (XmssSecretKey xmss = XmssSecretKey.fromSeedPruned(bytes(7), 0, 15)) {
            byte[] cache = xmss.cacheToBytes();
            byte[] publicKey = xmss.publicKey();
            try (XmssSecretKey loaded = XmssSecretKey.fromCacheBytes(bytes(7), publicKey, cache)) {
                assertArrayEquals(xmss.publicKey(), loaded.publicKey());
                assertEquals(0, loaded.firstLeafIndex());
                assertEquals(15, loaded.lastLeafIndex());
                assertArrayEquals(cache, loaded.cacheToBytes());
                byte[] signature = loaded.sign(message, 3);
                assertArrayEquals(xmss.sign(message, 3), signature);
                assertTrue(LeanPq.xmssVerify(xmss.publicKey(), message, signature));
            }
            byte[] truncated = Arrays.copyOf(cache, cache.length - 1);
            byte[] tampered = cache.clone();
            tampered[tampered.length - 1] ^= 1;
            byte[] otherKey;
            try (XmssSecretKey other = XmssSecretKey.fromSeedPruned(bytes(8), 0, 15)) {
                otherKey = other.publicKey();
            }
            assertThrows(LeanPqException.class, () -> XmssSecretKey.fromCacheBytes(bytes(7), publicKey, truncated));
            assertThrows(LeanPqException.class, () -> XmssSecretKey.fromCacheBytes(bytes(7), publicKey, tampered));
            assertThrows(LeanPqException.class, () -> XmssSecretKey.fromCacheBytes(bytes(7), otherKey, cache));
            assertThrows(IllegalArgumentException.class, () -> XmssSecretKey.fromCacheBytes(new byte[31], publicKey, cache));
        }
    }

    @Test
    void vrfMatchesThePinnedVector() {
        byte[] root = hex("c7e3eaa5a1af5e528e56beb589b4d1c579f5fb8939ddd7f6b1ce2141bc096b45");
        try (VrfKey key = VrfKey.fromSeedPruned(bytes(9), 100, 200)) {
            assertArrayEquals(root, key.root());
            byte[] proof = key.proof(150);
            assertEquals(1024, proof.length);
            assertTrue(LeanPq.vrfVerify(root, 150, proof));
            assertFalse(LeanPq.vrfVerify(root, 151, proof));
            assertFalse(LeanPq.vrfVerify(root, 150, Arrays.copyOf(proof, proof.length - 1)));
            for (long slot : new long[] {100, 199}) {
                assertTrue(LeanPq.vrfVerify(root, slot, key.proof(slot)));
            }
        }
    }

    @Test
    void vrfKeyLoadsFromItsCache() {
        byte[] root = hex("c7e3eaa5a1af5e528e56beb589b4d1c579f5fb8939ddd7f6b1ce2141bc096b45");
        try (VrfKey key = VrfKey.fromSeedPruned(bytes(9), 100, 200)) {
            byte[] cache = key.cacheToBytes();
            try (VrfKey loaded = VrfKey.fromCacheBytes(bytes(9), root, cache)) {
                assertArrayEquals(cache, loaded.cacheToBytes());
                assertTrue(LeanPq.vrfVerify(root, 150, loaded.proof(150)));
            }
            byte[] truncated = Arrays.copyOf(cache, cache.length - 1);
            assertThrows(LeanPqException.class, () -> VrfKey.fromCacheBytes(bytes(9), root, truncated));
            assertThrows(LeanPqException.class, () -> VrfKey.fromCacheBytes(bytes(9), new byte[32], cache));
            assertThrows(IllegalArgumentException.class, () -> VrfKey.fromCacheBytes(new byte[31], root, cache));
        }
    }

    @Test
    void vrfRejectsBadInput() {
        try (VrfKey key = VrfKey.fromSeedPruned(bytes(9), 100, 200)) {
            assertThrows(LeanPqException.class, () -> key.proof(99));
            assertThrows(LeanPqException.class, () -> key.proof(200));
        }
        assertThrows(LeanPqException.class, () -> VrfKey.fromSeedPruned(bytes(9), 100, 100));
        assertThrows(LeanPqException.class, () -> VrfKey.fromSeedPruned(bytes(9), 0, (1L << 31) + 1));
        assertThrows(IllegalArgumentException.class, () -> VrfKey.fromSeedPruned(bytes(9), 0, 1L << 32));
        assertThrows(IllegalArgumentException.class, () -> VrfKey.fromSeedPruned(new byte[31], 100, 200));
    }

    @Test
    void aggregatesBothSchemesRecursively() {
        byte[] first = bytes(0x11);
        byte[] second = bytes(0x22);
        try (XmssSecretKey xmss = XmssSecretKey.fromSeedPruned(bytes(5), 0, 15);
             SphincsSecretKey sphincs = SphincsSecretKey.fromSeed(bytes(6))) {
            byte[] xmssKey = xmss.publicKey();
            byte[] sphincsKey = sphincs.publicKey();
            try (Aggregate left = LeanPq.aggregate(
                     Collections.emptyList(), Arrays.asList(new SignedMessage(xmssKey, first, xmss.sign(first, 0))), Collections.emptyList());
                 Aggregate right = LeanPq.aggregate(
                     Collections.emptyList(), Collections.emptyList(), Arrays.asList(new SignedMessage(sphincsKey, second, sphincs.sign(second))));
                 Aggregate root = LeanPq.aggregate(
                     Arrays.asList(left, right), Arrays.asList(new SignedMessage(xmssKey, second, xmss.sign(second, 1))), Collections.emptyList());
                 Aggregate received = Aggregate.fromBytes(root.toBytes(), root.xmssClaims(), root.sphincsClaims())) {
                List<SignatureClaim> xmssClaims = received.xmssClaims();
                assertEquals(2, xmssClaims.size());
                assertEquals(
                    new HashSet<>(Arrays.asList(new SignatureClaim(xmssKey, first), new SignatureClaim(xmssKey, second))),
                    new HashSet<>(xmssClaims));
                assertEquals(Arrays.asList(new SignatureClaim(sphincsKey, second)), received.sphincsClaims());
                assertArrayEquals(root.toBytes(), received.toBytes());

                byte[] proof = root.toBytes();
                List<SignatureClaim> sphincsClaims = root.sphincsClaims();
                // The receiver may list the claims in any order, and a repeated claim counts once.
                List<SignatureClaim> reordered = Arrays.asList(xmssClaims.get(1), xmssClaims.get(0), xmssClaims.get(1));
                try (Aggregate rebuilt = Aggregate.fromBytes(proof, reordered, sphincsClaims)) {
                    assertEquals(xmssClaims, rebuilt.xmssClaims());
                    assertEquals(sphincsClaims, rebuilt.sphincsClaims());
                }

                assertThrows(LeanPqException.class,
                    () -> Aggregate.fromBytes(proof, Arrays.asList(xmssClaims.get(0)), sphincsClaims));
                assertThrows(LeanPqException.class,
                    () -> Aggregate.fromBytes(proof, xmssClaims, Collections.emptyList()));
                assertThrows(LeanPqException.class, () -> Aggregate.fromBytes(proof,
                    Arrays.asList(new SignatureClaim(xmssKey, first), new SignatureClaim(xmssKey, bytes(0x33))), sphincsClaims));
                assertThrows(LeanPqException.class, () -> Aggregate.fromBytes(proof, sphincsClaims, xmssClaims));

                // Re-aggregating the root can keep only some of its claims, each one it covers.
                try (Aggregate only = LeanPq.aggregateOnly(
                         Arrays.asList(root), Collections.emptyList(), Collections.emptyList(),
                         Arrays.asList(xmssClaims.get(0)), Collections.emptyList())) {
                    assertEquals(Arrays.asList(xmssClaims.get(0)), only.xmssClaims());
                    assertEquals(Collections.emptyList(), only.sphincsClaims());
                }
                LeanPqException uncovered = assertThrows(LeanPqException.class, () -> LeanPq.aggregateOnly(
                    Arrays.asList(root), Collections.emptyList(), Collections.emptyList(),
                    Arrays.asList(new SignatureClaim(xmssKey, bytes(0x33))), Collections.emptyList()));
                assertTrue(uncovered.getMessage().contains("not covered by the inputs"), uncovered.getMessage());

                byte[] tampered = proof.clone();
                tampered[tampered.length - 1] ^= 1;
                assertThrows(LeanPqException.class, () -> Aggregate.fromBytes(tampered, xmssClaims, sphincsClaims));
                byte[] truncated = Arrays.copyOf(proof, proof.length - 1);
                assertThrows(LeanPqException.class, () -> Aggregate.fromBytes(truncated, xmssClaims, sphincsClaims));
                assertThrows(LeanPqException.class, () -> Aggregate.fromBytes(new byte[0], xmssClaims, sphincsClaims));
            }
        }
    }

    @Test
    void rejectsAnEmptyAggregation() {
        LeanPqException error = assertThrows(LeanPqException.class,
            () -> LeanPq.aggregate(Collections.emptyList(), Collections.emptyList(), Collections.emptyList()));
        assertTrue(error.getMessage().contains("nothing to publish"), error::getMessage);
    }

    @Test
    void exportsTheProtocolVersion() {
        assertTrue(LeanPq.protocolVersion() >= 1);
    }

    @Test
    void setupKeepsItsFirstThreadCount() {
        // 0, the count aggregating starts the prover with.
        LeanPq.setup(0);
        LeanPq.setLowMemory(false);
        assertThrows(LeanPqException.class, () -> LeanPq.setup(1));
    }

    @Test
    void closeDefersDestructionUntilTheLastBorrowEnds() {
        AtomicInteger destroyed = new AtomicInteger();
        Pointer pointer = Pointer.createConstant(1);
        try (NativeHandle handle = new NativeHandle(pointer, value -> {
            assertEquals(pointer, value);
            destroyed.incrementAndGet();
        })) {
            try (NativeHandle.Borrow first = handle.borrow();
                 NativeHandle.Borrow second = handle.borrow()) {
                handle.close();
                handle.close();
                assertThrows(IllegalStateException.class, handle::borrow);
                first.close();
                assertEquals(pointer, second.pointer());
                assertEquals(0, destroyed.get());
            }
            assertEquals(1, destroyed.get());
        }
        assertEquals(1, destroyed.get());
    }

    private static byte[] bytes(int value) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }

    /** Java 8 has no hex parser: an even number of hex digits, as bytes. */
    private static byte[] hex(String digits) {
        byte[] bytes = new byte[digits.length() / 2];
        for (int index = 0; index < bytes.length; index++) {
            bytes[index] = (byte) Integer.parseInt(digits.substring(2 * index, 2 * index + 2), 16);
        }
        return bytes;
    }
}
