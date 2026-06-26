
CertificateHacker.java
KeyBoxManager.java
TrickyStoreService.java
keystore/java/android/security/keystore2
AndroidKeyStoreKeyPairGeneratorSpi.java
AndroidKeyStoreSpi.java
services
core/java/com/android/server
am
ActivityManagerService.java
pm
ComputerEngine.java
spoof
AxSpoofManagerInternal.java
AxSpoofManagerService.java
java/com/android/server
SystemServer.java
Search within code
 
‎core/java/android/app/ActivityThread.java‎
+19
Lines changed: 19 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -195,6 +195,8 @@
import android.se.omapi.SeServiceManager;
import android.security.NetworkSecurityPolicy;
import android.security.net.config.NetworkSecurityConfigProvider;
import android.security.gameprops.GamePropsSpoofService;
import android.security.pif.PlayIntegritySpoofService;
import android.system.ErrnoException;
import android.telephony.TelephonyFrameworkInitializer;
import android.util.AndroidRuntimeException;
@@ -8206,6 +8208,23 @@ private void handleBindApplication(AppBindData data) {
        final ContextImpl appContext = ContextImpl.createAppContext(this, data.info);
        mConfigurationController.updateLocaleListFromAppContext(appContext);

        GamePropsSpoofService gamePropsService = GamePropsSpoofService.getInstance();
        if (gamePropsService.isEnabled()) {
            gamePropsService.spoofForPackage(data.appInfo.packageName);
        }
        PlayIntegritySpoofService pifService = PlayIntegritySpoofService.getInstance();
        if (pifService.shouldSpoof(data.processName)) {
            pifService.spoofBuildFields(data.processName);
            if (pifService.isSpoofSignatureEnabled()) {
                pifService.spoofSignature();
            }
        }
        if (pifService.shouldSpoofPhotos(data.appInfo.packageName)) {
            pifService.spoofPhotosProps();
        }
        // Initialize the default http proxy in this process.
        Trace.traceBegin(Trace.TRACE_TAG_ACTIVITY_MANAGER, "Setup proxies");
        try {
‎core/java/android/app/ApplicationPackageManager.java‎
+7
Lines changed: 7 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -124,6 +124,7 @@
import android.ravenwood.annotation.RavenwoodRedirectionClass;
import android.ravenwood.annotation.RavenwoodReplace;
import android.ravenwood.annotation.RavenwoodSupported.RavenwoodProvidingImplementation;
import android.security.pif.PlayIntegritySpoofService;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
@@ -848,6 +849,12 @@ public boolean hasSystemFeature(String name, int version) {
        //    * IPC-retrieved system features (lazily cached, requires per-feature IPC)
        // TODO(b/375000483): Refactor all of this logic, including flag queries, into
        // the SystemFeaturesCache class after initial rollout and validation.
        PlayIntegritySpoofService pifService = PlayIntegritySpoofService.getInstance();
        Boolean spoofedResult = pifService.hasSystemFeature(name, version);
        if (spoofedResult != null) {
            return spoofedResult;
        }
        Boolean maybeHasSystemFeature = RoSystemFeatures.maybeHasFeature(name, version);
        if (maybeHasSystemFeature != null) {
            return maybeHasSystemFeature;
‎core/java/android/app/IActivityManager.aidl‎
+6
Lines changed: 6 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -1066,4 +1066,10 @@ interface IActivityManager {
     * Unregisters the listener previously registered for ANR warning.
     */
    void unregisterAnrWarningListener(in IAnrWarningCallback callback);
    String getSpoofPifConfig();
    String getSpoofGamePropsConfig();
    String getSpoofTrickyStoreTarget();
    String getSpoofTrickyStoreKeyBox();
    String getSpoofTrickyStorePatch();
}
‎core/java/android/provider/Settings.java‎
+25
Lines changed: 25 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -14395,6 +14395,31 @@ public static void setLocationProviderEnabled(ContentResolver cr,
        @FlaggedApi("com.android.server.notification.favorites_incoming_call_lights")
        public static final String LIGHT_ANIMATION_FAVORITE_CALLS_ENABLED =
                "light_animation_favorite_calls_enabled";
        /**
         * @hide
         */
        public static final String SPOOF_PIF_CONFIG = "spoof_pif_config";
        /**
         * @hide
         */
        public static final String SPOOF_GAMEPROPS_CONFIG = "spoof_gameprops_config";
        /**
         * @hide
         */
        public static final String SPOOF_TRICKYSTORE_TARGET = "spoof_trickystore_target";
        /**
         * @hide
         */
        public static final String SPOOF_TRICKYSTORE_KEYBOX = "spoof_trickystore_keybox";
        /**
         * @hide
         */
        public static final String SPOOF_TRICKYSTORE_PATCH = "spoof_trickystore_patch";
    }

    /**
‎core/java/android/security/gameprops/GamePropsSpoofService.java‎
+252
Lines changed: 252 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -0,0 +1,252 @@
/*
 * Copyright (C) 2025-2026 AxionOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package android.security.gameprops;
import android.app.ActivityManager;
import android.app.IActivityManager;
import android.os.Build;
import android.util.JsonReader;
import android.util.Log;
import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
/**
 * @hide
 */
public final class GamePropsSpoofService {
    private static final String TAG = "GameProps";
    private static GamePropsSpoofService sInstance;
    private volatile boolean mEnabled = false;
    private volatile boolean mDebug = false;
    private final Map<String, Map<String, String>> mGameConfigs = new ConcurrentHashMap<>();
    private volatile boolean mConfigLoaded = false;
    private GamePropsSpoofService() {}
    /**
     * @hide
     */
    public static synchronized GamePropsSpoofService getInstance() {
        if (sInstance == null) {
            sInstance = new GamePropsSpoofService();
            sInstance.loadConfig();
        }
        return sInstance;
    }
    /**
     * @hide
     */
    public void loadConfig() {
        mGameConfigs.clear();
        mEnabled = false;
        mConfigLoaded = false;
        IActivityManager service = ActivityManager.getService();
        if (service == null) {
            Log.w(TAG, "ActivityManager not ready, skipping gameprops config load");
            return;
        }
        String content;
        try {
            content = service.getSpoofGamePropsConfig();
        } catch (Throwable e) {
            Log.e(TAG, "Failed to fetch gameprops config from system_server", e);
            return;
        }
        if (content == null || content.isEmpty()) {
            Log.w(TAG, "No gameprops config in Settings.Secure");
            return;
        }
        try {
            parseJson(content);
            mConfigLoaded = true;
            Log.i(TAG, "Game props config loaded, games=" + mGameConfigs.size()
                    + ", enabled=" + mEnabled);
        } catch (Throwable e) {
            Log.e(TAG, "Failed to parse game props config", e);
        }
    }
    private void parseJson(String content) {
        try (JsonReader reader = new JsonReader(new StringReader(content))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                
                if ("enabled".equals(key)) {
                    mEnabled = reader.nextBoolean();
                } else if ("debug".equals(key)) {
                    mDebug = reader.nextBoolean();
                } else if ("games".equals(key)) {
                    parseGames(reader);
                } else {
                    reader.skipValue();
                }
            }
            reader.endObject();
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse JSON config", e);
        }
    }
    private void parseGames(JsonReader reader) throws IOException {
        reader.beginObject();
        while (reader.hasNext()) {
            String packageName = reader.nextName();
            Map<String, String> gameProps = new HashMap<>();
            
            reader.beginObject();
            while (reader.hasNext()) {
                String propKey = reader.nextName();
                String propValue = reader.nextString();
                gameProps.put(propKey, propValue);
            }
            reader.endObject();
            
            if (!gameProps.isEmpty()) {
                mGameConfigs.put(packageName, gameProps);
                if (mDebug) {
                    Log.d(TAG, "Loaded config for " + packageName + ": " + gameProps.size() + " props");
                }
            }
        }
        reader.endObject();
    }
    /**
     * @hide
     */
    public void spoofForPackage(String packageName) {
        if (!mEnabled || !mConfigLoaded || packageName == null) {
            return;
        }
        Map<String, String> gameProps = mGameConfigs.get(packageName);
        if (gameProps == null || gameProps.isEmpty()) {
            if (mDebug) {
                Log.d(TAG, "No config found for package: " + packageName);
            }
            return;
        }
        if (mDebug) {
            Log.d(TAG, "Spoofing props for game: " + packageName);
        }
        for (Map.Entry<String, String> entry : gameProps.entrySet()) {
            spoofField(entry.getKey(), entry.getValue(), packageName);
        }
    }
    private void spoofField(String fieldName, String value, String packageName) {
        if (value == null || value.isEmpty()) {
            if (mDebug) Log.d(TAG, fieldName + " is empty, skipping");
            return;
        }
        try {
            Field field = getField(Build.class, fieldName);
            if (field == null) {
                field = getField(Build.VERSION.class, fieldName);
            }
            if (field == null) {
                if (mDebug) Log.d(TAG, "Field not found: " + fieldName);
                return;
            }
            field.setAccessible(true);
            String oldValue = String.valueOf(field.get(null));
            if (value.equals(oldValue)) {
                if (mDebug) Log.d(TAG, "[" + fieldName + "]: " + value + " (unchanged)");
                return;
            }
            Class<?> fieldType = field.getType();
            Object newValue;
            if (fieldType == String.class) {
                newValue = value;
            } else if (fieldType == int.class) {
                newValue = Integer.parseInt(value);
            } else if (fieldType == long.class) {
                newValue = Long.parseLong(value);
            } else if (fieldType == boolean.class) {
                newValue = Boolean.parseBoolean(value);
            } else {
                Log.w(TAG, "Unsupported field type: " + fieldType);
                return;
            }
            field.set(null, newValue);
            if (mDebug) {
                Log.d(TAG, "[" + packageName + "][" + fieldName + "]: " + oldValue + " -> " + value);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to spoof " + fieldName + " for " + packageName, e);
        }
    }
    private Field getField(Class<?> clazz, String fieldName) {
        try {
            return clazz.getDeclaredField(fieldName);
        } catch (NoSuchFieldException e) {
            return null;
        }
    }
    /**
     * @hide
     */
    public boolean isEnabled() {
        return mEnabled && mConfigLoaded;
    }
    /**
     * @hide
     */
    public boolean hasConfigForPackage(String packageName) {
        return mGameConfigs.containsKey(packageName);
    }
    /**
     * @hide
     */
    public Map<String, Map<String, String>> getAllGameConfigs() {
        return new ConcurrentHashMap<>(mGameConfigs);
    }
    /**
     * @hide
     */
    public boolean isConfigLoaded() {
        return mConfigLoaded;
    }
}
‎core/java/android/security/pif/PlayIntegritySpoofService.java‎
+563
Lines changed: 563 additions & 0 deletions
Large diffs are not rendered by default.
‎core/java/android/security/trickystore/AttestationUtils.java‎
+300
Lines changed: 300 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -0,0 +1,300 @@
package android.security.trickystore;
import android.os.Build;
import android.os.SystemProperties;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;
import com.android.internal.org.bouncycastle.asn1.*;
import java.io.ByteArrayInputStream;
import java.security.*;
import java.security.cert.*;
/**
 * @hide
 */
public final class AttestationUtils {
    private static final String TAG = "AttestationUtils";
    private static byte[] sBootKey;
    private static byte[] sBootHash;
    private static volatile boolean sTeeBroken = false;
    private AttestationUtils() {}
    public static void setTeeBroken(boolean broken) {
        sTeeBroken = broken;
    }
    public static boolean isTeeBroken() {
        return sTeeBroken;
    }
    public static byte[] getBootKey() {
        if (sBootKey == null) {
            sBootKey = generateRandomBytes(32);
        }
        return sBootKey;
    }
    public static byte[] getBootHash() {
        if (sBootHash == null) {
            sBootHash = getBootHashFromProp();
            if (sBootHash == null && !sTeeBroken) {
                sBootHash = extractBootHashFromTee();
            }
            if (sBootHash == null) {
                Log.w(TAG, "Failed to get boot hash from prop and TEE, using random bytes");
                sBootHash = generateRandomBytes(32);
            }
        }
        return sBootHash;
    }
    public static void initBootHash() {
        Log.i(TAG, "initBootHash: Starting boot hash initialization");
        byte[] hash = getBootHashFromProp();
        if (hash != null) {
            sBootHash = hash;
            Log.i(TAG, "initBootHash: Boot hash already set from prop: " + bytesToHex(hash));
            return;
        }
        Log.i(TAG, "initBootHash: No prop set, attempting TEE extraction");
        hash = extractBootHashFromTee();
        if (hash != null) {
            sBootHash = hash;
            Log.i(TAG, "initBootHash: TEE extraction successful, setting prop");
            setVbmetaDigestProp(bytesToHex(hash));
        } else {
            Log.e(TAG, "initBootHash: Failed to extract boot hash from TEE");
        }
    }
    private static void setVbmetaDigestProp(String digest) {
        try {
            SystemProperties.set("ro.boot.vbmeta.digest", digest);
            Log.i(TAG, "Set ro.boot.vbmeta.digest property to TEE boot hash");
        } catch (Exception e) {
            Log.e(TAG, "Failed to set vbmeta.digest property", e);
        }
    }
    private static byte[] extractBootHashFromTee() {
        try {
            String alias = "trickystore_attestation_key";
            
            KeyPairGenerator kpg = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setAttestationChallenge(new byte[32])
                    .build();
            kpg.initialize(spec);
            kpg.generateKeyPair();
            
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            java.security.cert.Certificate[] chain = ks.getCertificateChain(alias);
            
            if (chain == null || chain.length == 0) {
                Log.e(TAG, "No certificate chain from AndroidKeyStore");
                ks.deleteEntry(alias);
                return null;
            }
            
            X509Certificate leafCert = (X509Certificate) chain[0];
            byte[] extValue = leafCert.getExtensionValue("1.3.6.1.4.1.11129.2.1.17");
            
            ks.deleteEntry(alias);
            
            if (extValue == null) {
                Log.e(TAG, "No attestation extension in certificate");
                return null;
            }
            
            ASN1InputStream ais = new ASN1InputStream(extValue);
            ASN1OctetString octet = (ASN1OctetString) ais.readObject();
            ais.close();
            
            ASN1InputStream seqStream = new ASN1InputStream(octet.getOctets());
            ASN1Sequence keyDesc = (ASN1Sequence) seqStream.readObject();
            seqStream.close();
            
            ASN1Sequence teeEnforced = (ASN1Sequence) keyDesc.getObjectAt(7);
            
            for (int i = 0; i < teeEnforced.size(); i++) {
                ASN1TaggedObject tagged = (ASN1TaggedObject) teeEnforced.getObjectAt(i);
                if (tagged.getTagNo() == 704) {
                    ASN1Sequence rootOfTrust = (ASN1Sequence) tagged.getBaseObject();
                    if (rootOfTrust.size() >= 4) {
                        ASN1OctetString bootHashOctet = (ASN1OctetString) rootOfTrust.getObjectAt(3);
                        byte[] hash = bootHashOctet.getOctets();
                        Log.i(TAG, "Extracted boot hash from TEE: " + bytesToHex(hash));
                        return hash;
                    }
                }
            }
            
            Log.e(TAG, "RootOfTrust not found in TEE enforced list");
            return null;
        } catch (Exception e) {
            Log.e(TAG, "Failed to extract boot hash from TEE", e);
            return null;
        }
    }
    public static byte[] getBootHashFromProp() {
        String digest = SystemProperties.get("ro.boot.vbmeta.digest", null);
        if (digest == null || digest.isEmpty() || digest.length() != 64) {
            return null;
        }
        try {
            return hexStringToByteArray(digest);
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse vbmeta.digest", e);
            return null;
        }
    }
    public static int getOsVersion() {
        switch (Build.VERSION.SDK_INT) {
            case Build.VERSION_CODES.Q: return 100000;
            case Build.VERSION_CODES.R: return 110000;
            case Build.VERSION_CODES.S: return 120000;
            case Build.VERSION_CODES.S_V2: return 120100;
            case Build.VERSION_CODES.TIRAMISU: return 130000;
            case Build.VERSION_CODES.UPSIDE_DOWN_CAKE: return 140000;
            case Build.VERSION_CODES.VANILLA_ICE_CREAM: return 150000;
            default: return 160000;
        }
    }
    public static int getAttestVersion() {
        switch (Build.VERSION.SDK_INT) {
            case Build.VERSION_CODES.Q:
            case Build.VERSION_CODES.R:
                return 4;
            case Build.VERSION_CODES.S:
            case Build.VERSION_CODES.S_V2:
                return 100;
            case Build.VERSION_CODES.TIRAMISU:
                return 200;
            case Build.VERSION_CODES.UPSIDE_DOWN_CAKE:
            case Build.VERSION_CODES.VANILLA_ICE_CREAM:
                return 300;
            default:
                return 400;
        }
    }
    public static int getKeymasterVersion() {
        int attestVersion = getAttestVersion();
        return attestVersion == 4 ? 41 : attestVersion;
    }
    public static int getPatchLevel(boolean isLong) {
        TrickyStoreService.CustomPatchLevel customLevel = 
            TrickyStoreService.getInstance().getCustomPatchLevel();
        if (customLevel != null && customLevel.system != null) {
            Integer parsed = parsePatchLevel(customLevel.system, isLong);
            if (parsed != null) return parsed;
        }
        return convertPatchLevel(Build.VERSION.SECURITY_PATCH, isLong);
    }
    public static int getVendorPatchLevel(boolean isLong) {
        TrickyStoreService.CustomPatchLevel customLevel = 
            TrickyStoreService.getInstance().getCustomPatchLevel();
        if (customLevel != null && customLevel.vendor != null) {
            Integer parsed = parsePatchLevel(customLevel.vendor, isLong);
            if (parsed != null) return parsed;
        }
        return convertPatchLevel(Build.VERSION.SECURITY_PATCH, isLong);
    }
    public static int getBootPatchLevel(boolean isLong) {
        TrickyStoreService.CustomPatchLevel customLevel = 
            TrickyStoreService.getInstance().getCustomPatchLevel();
        if (customLevel != null && customLevel.boot != null) {
            Integer parsed = parsePatchLevel(customLevel.boot, isLong);
            if (parsed != null) return parsed;
        }
        return convertPatchLevel(Build.VERSION.SECURITY_PATCH, isLong);
    }
    private static Integer parsePatchLevel(String value, boolean isLong) {
        if (value == null || value.equalsIgnoreCase("no") || value.equalsIgnoreCase("prop")) {
            return null;
        }
        String normalized = value.replace("-", "");
        try {
            if (normalized.length() == 8) {
                int year = Integer.parseInt(normalized.substring(0, 4));
                int month = Integer.parseInt(normalized.substring(4, 6));
                int day = Integer.parseInt(normalized.substring(6, 8));
                return isLong ? year * 10000 + month * 100 + day : year * 100 + month;
            } else if (normalized.length() == 6) {
                int year = Integer.parseInt(normalized.substring(0, 4));
                int month = Integer.parseInt(normalized.substring(4, 6));
                return isLong ? year * 10000 + month * 100 : year * 100 + month;
            }
        } catch (NumberFormatException e) {
            Log.e(TAG, "Failed to parse patch level: " + value, e);
        }
        return null;
    }
    public static int convertPatchLevel(String patchString, boolean isLong) {
        try {
            String[] parts = patchString.split("-");
            if (isLong && parts.length >= 3) {
                return Integer.parseInt(parts[0]) * 10000 + 
                       Integer.parseInt(parts[1]) * 100 + 
                       Integer.parseInt(parts[2]);
            } else if (parts.length >= 2) {
                return Integer.parseInt(parts[0]) * 100 + Integer.parseInt(parts[1]);
            }
        } catch (Exception e) {
            Log.e(TAG, "Invalid patch level format: " + patchString, e);
        }
        return 202404;
    }
    public static byte[] computeModuleHash() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return digest.digest(new byte[0]);
        } catch (Exception e) {
            Log.e(TAG, "Failed to compute module hash", e);
            return new byte[32];
        }
    }
    private static byte[] generateRandomBytes(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
    private static byte[] hexStringToByteArray(String hex) {
        int len = hex.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(hex.charAt(i), 16) << 4)
                    + Character.digit(hex.charAt(i + 1), 16));
        }
        return data;
    }
    public static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
‎core/java/android/security/trickystore/CertificateGenerator.java‎
+340
Lines changed: 340 additions & 0 deletions
Original file line number	Diff line number	Diff line change
@@ -0,0 +1,340 @@
package android.security.trickystore;
import android.app.ActivityThread;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.util.Log;
import com.android.internal.org.bouncycastle.asn1.ASN1Boolean;
import com.android.internal.org.bouncycastle.asn1.ASN1Encodable;
import com.android.internal.org.bouncycastle.asn1.ASN1EncodableVector;
import com.android.internal.org.bouncycastle.asn1.ASN1Enumerated;
import com.android.internal.org.bouncycastle.asn1.ASN1Integer;
import com.android.internal.org.bouncycastle.asn1.ASN1ObjectIdentifier;
import com.android.internal.org.bouncycastle.asn1.ASN1OctetString;
import com.android.internal.org.bouncycastle.asn1.DEROctetString;
import com.android.internal.org.bouncycastle.asn1.DERSequence;
import com.android.internal.org.bouncycastle.asn1.DERSet;
import com.android.internal.org.bouncycastle.asn1.DERTaggedObject;
import com.android.internal.org.bouncycastle.asn1.DERNull;
import com.android.internal.org.bouncycastle.asn1.x500.X500Name;
import com.android.internal.org.bouncycastle.asn1.x509.Extension;
import com.android.internal.org.bouncycastle.asn1.x509.KeyUsage;
import com.android.internal.org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import com.android.internal.org.bouncycastle.cert.X509CertificateHolder;
import com.android.internal.org.bouncycastle.cert.X509v3CertificateBuilder;
import com.android.internal.org.bouncycastle.jce.provider.BouncyCastleProvider;
import com.android.internal.org.bouncycastle.operator.ContentSigner;
import com.android.internal.org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.security.auth.x500.X500Principal;
/**
 * @hide
 */
public final class CertificateGenerator {
    private static final String TAG = "CertificateGenerator";
    
    public static final ASN1ObjectIdentifier ATTESTATION_OID = 
        new ASN1ObjectIdentifier("1.3.6.1.4.1.11129.2.1.17");
    private CertificateGenerator() {}
    /** @hide */
    public static class KeyGenParameters {
        public int keySize;
        public int algorithm;
        public BigInteger certificateSerial;
        public Date certificateNotBefore;
        public Date certificateNotAfter;
        public X500Principal certificateSubject;
        public BigInteger rsaPublicExponent;
        public int ecCurve;
        public String ecCurveName;
        public List<Integer> purpose = new ArrayList<>();
        public List<Integer> digest = new ArrayList<>();
        public byte[] attestationChallenge;
        public byte[] brand;
        public byte[] device;
        public byte[] product;
        public byte[] manufacturer;
        public byte[] model;
        public String getEcCurveName() {
            if (ecCurveName != null) return ecCurveName;
            switch (keySize) {
                case 224: return "secp224r1";
                case 256: return "secp256r1";
                case 384: return "secp384r1";
                case 521: return "secp521r1";
                default: return "secp256r1";
            }
        }
    }
    public static KeyPair generateKeyPair(KeyGenParameters params) {
        try {
            KeyPairGenerator kpg;
            if (params.algorithm == 3) {
                kpg = KeyPairGenerator.getInstance("EC");
                kpg.initialize(new ECGenParameterSpec(params.getEcCurveName()));
            } else if (params.algorithm == 1) {
                kpg = KeyPairGenerator.getInstance("RSA");
                kpg.initialize(new RSAKeyGenParameterSpec(
                    params.keySize, 
                    params.rsaPublicExponent != null ? params.rsaPublicExponent : RSAKeyGenParameterSpec.F4
                ));
            } else {
                Log.e(TAG, "Unsupported algorithm: " + params.algorithm);
                return null;
            }
            return kpg.generateKeyPair();
        } catch (Exception e) {
            Log.e(TAG, "Failed to generate key pair", e);
            return null;
        }
    }
    public static List<Certificate> generateCertificateChain(
            KeyPair keyPair,
            KeyGenParameters params,
            int securityLevel,
            int uid) {
        
        KeyBoxManager keyboxManager = TrickyStoreService.getInstance().getKeyBoxManager();
        String algorithm = params.algorithm == 3 ? "EC" : "RSA";
        KeyBoxManager.KeyBox keybox = keyboxManager.getKeybox(algorithm);
        
        if (keybox == null) {
            Log.e(TAG, "No keybox found for algorithm: " + algorithm);
            return null;
        }
        try {
            X509CertificateHolder issuerHolder = new X509CertificateHolder(
                keybox.certificates.get(0).getEncoded());
            X500Name issuer = issuerHolder.getSubject();
            X509Certificate leaf = buildCertificate(keyPair, keybox, params, issuer, securityLevel, uid);
            List<Certificate> chain = new ArrayList<>();
            chain.add(leaf);
            chain.addAll(keybox.certificates);
            return chain;
        } catch (Exception e) {
            Log.e(TAG, "Failed to generate certificate chain", e);
            return null;
        }
    }
    private static X509Certificate buildCertificate(
            KeyPair keyPair,
            KeyBoxManager.KeyBox keybox,
            KeyGenParameters params,
            X500Name issuer,
            int securityLevel,
            int uid) throws Exception {
        BigInteger serial = params.certificateSerial != null ? 
            params.certificateSerial : BigInteger.ONE;
        Date notBefore = params.certificateNotBefore != null ? 
            params.certificateNotBefore : new Date();
        Date notAfter = params.certificateNotAfter != null ? 
            params.certificateNotAfter : 
            ((X509Certificate) keybox.certificates.get(0)).getNotAfter();
        X500Name subject = params.certificateSubject != null ? 
            X500Name.getInstance(params.certificateSubject.getEncoded()) : new X500Name("CN=Android Keystore Key");
        SubjectPublicKeyInfo publicKeyInfo = SubjectPublicKeyInfo.getInstance(
            keyPair.getPublic().getEncoded());
        X509v3CertificateBuilder builder = new X509v3CertificateBuilder(
            issuer,
            serial,
            notBefore,
            notAfter,
            subject,
            publicKeyInfo
        );
        builder.addExtension(Extension.keyUsage, true, new KeyUsage(KeyUsage.keyCertSign));
        builder.addExtension(buildAttestExtension(params, securityLevel, uid));
        String sigAlg = params.algorithm == 3 ? "SHA256withECDSA" : "SHA256withRSA";
        JcaContentSignerBuilder signerBuilder = new JcaContentSignerBuilder(sigAlg);
        if (params.algorithm == 3) {
            signerBuilder.setProvider(new BouncyCastleProvider());
        }
        ContentSigner signer = signerBuilder.build(keybox.keyPair.getPrivate());
        X509CertificateHolder holder = builder.build(signer);
        CertificateFactory certFactory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) certFactory.generateCertificate(
            new ByteArrayInputStream(holder.getEncoded()));
    }
    private static Extension buildAttestExtension(KeyGenParameters params, int securityLevel, int uid) {
        try {
            byte[] bootKey = AttestationUtils.getBootKey();
            byte[] bootHash = AttestationUtils.getBootHash();
            ASN1Encodable[] rootOfTrustElements = new ASN1Encodable[] {
                new DEROctetString(bootKey),
                ASN1Boolean.TRUE,
                new ASN1Enumerated(0),
                new DEROctetString(bootHash)
            };
            DERSequence rootOfTrust = new DERSequence(rootOfTrustElements);
            ASN1EncodableVector teeEnforced = new ASN1EncodableVector();
            ASN1Integer[] purposes = new ASN1Integer[params.purpose.size()];
            for (int i = 0; i < params.purpose.size(); i++) {
                purposes[i] = new ASN1Integer(params.purpose.get(i));
            }
            teeEnforced.add(new DERTaggedObject(true, 1, new DERSet(purposes)));
            teeEnforced.add(new DERTaggedObject(true, 2, new ASN1Integer(params.algorithm)));
            teeEnforced.add(new DERTaggedObject(true, 3, new ASN1Integer(params.keySize)));
            ASN1Integer[] digests = new ASN1Integer[params.digest.size()];
            for (int i = 0; i < params.digest.size(); i++) {
                digests[i] = new ASN1Integer(params.digest.get(i));
            }
            teeEnforced.add(new DERTaggedObject(true, 5, new DERSet(digests)));
            teeEnforced.add(new DERTaggedObject(true, 10, new ASN1Integer(params.ecCurve)));
            teeEnforced.add(new DERTaggedObject(true, 503, DERNull.INSTANCE));
            teeEnforced.add(new DERTaggedObject(true, 702, new ASN1Integer(0)));
            teeEnforced.add(new DERTaggedObject(true, 704, rootOfTrust));
            teeEnforced.add(new DERTaggedObject(true, 705, new ASN1Integer(AttestationUtils.getOsVersion())));
            teeEnforced.add(new DERTaggedObject(true, 706, new ASN1Integer(AttestationUtils.getPatchLevel(false))));
            teeEnforced.add(new DERTaggedObject(true, 718, new ASN1Integer(AttestationUtils.getVendorPatchLevel(true))));
            teeEnforced.add(new DERTaggedObject(true, 719, new ASN1Integer(AttestationUtils.getBootPatchLevel(true))));
            if (params.brand != null) {
                teeEnforced.add(new DERTaggedObject(true, 710, new DEROctetString(params.brand)));
            }
            if (params.device != null) {
                teeEnforced.add(new DERTaggedObject(true, 711, new DEROctetString(params.device)));
            }
            if (params.product != null) {
                teeEnforced.add(new DERTaggedObject(true, 712, new DEROctetString(params.product)));
            }
            if (params.manufacturer != null) {
                teeEnforced.add(new DERTaggedObject(true, 716, new DEROctetString(params.manufacturer)));
            }
            if (params.model != null) {
                teeEnforced.add(new DERTaggedObject(true, 717, new DEROctetString(params.model)));
            }
            ASN1EncodableVector softwareEnforced = new ASN1EncodableVector();
            try {
                ASN1OctetString applicationId = createApplicationId(uid);
                softwareEnforced.add(new DERTaggedObject(true, 709, applicationId));
            } catch (Throwable e) {
                 Log.w(TAG, "Failed to create application ID", e);
            }
            softwareEnforced.add(new DERTaggedObject(true, 701, new ASN1Integer(System.currentTimeMillis())));
            ASN1Encodable[] keyDescriptionElements = new ASN1Encodable[] {
                new ASN1Integer(AttestationUtils.getAttestVersion()),
                new ASN1Enumerated(securityLevel),
                new ASN1Integer(AttestationUtils.getKeymasterVersion()),
                new ASN1Enumerated(securityLevel),
                new DEROctetString(params.attestationChallenge != null ? params.attestationChallenge : new byte[0]),
                new DEROctetString(new byte[0]),
                new DERSequence(softwareEnforced),
                new DERSequence(teeEnforced)
            };
            DERSequence keyDescription = new DERSequence(keyDescriptionElements);
            DEROctetString keyDescriptionOctets = new DEROctetString(keyDescription.getEncoded());
            return new Extension(ATTESTATION_OID, false, keyDescriptionOctets);
        } catch (Exception e) {
            Log.e(TAG, "Failed to build attestation extension", e);
            throw new RuntimeException(e);
        }
    }
    private static DEROctetString createApplicationId(int uid) throws Throwable {
        Context context = ActivityThread.currentApplication();
        if (context == null) {
            throw new IllegalStateException("createApplicationId: context not available from ActivityThread!");
        }
        PackageManager pm = context.getPackageManager();
        if (pm == null) {
            throw new IllegalStateException("createApplicationId: PackageManager not found!");
        }
        String[] packages = pm.getPackagesForUid(uid);
        if (packages == null || packages.length == 0) {
            throw new IllegalStateException("No packages found for UID: " + uid);
        }
        List<ASN1Encodable> packageInfoList = new ArrayList<>(packages.length);
        Set<ByteBuffer> signatures = new HashSet<>();
        MessageDigest dg = MessageDigest.getInstance("SHA-256");
        for (String name : packages) {
            PackageInfo info;
            try {
                info = pm.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
            } catch (PackageManager.NameNotFoundException e) {
                Log.w(TAG, "Package not found: " + name);
                continue;
            }
            if (info == null) continue;
            ASN1Encodable[] arr = new ASN1Encodable[2];
            arr[0] = new DEROctetString(name.getBytes(StandardCharsets.UTF_8));
            arr[1] = new ASN1Integer(info.getLongVersionCode());
            packageInfoList.add(new DERSequence(arr));
            if (info.signingInfo != null) {
                Signature[] signers = info.signingInfo.hasMultipleSigners()
                        ? info.signingInfo.getApkContentsSigners()
                        : info.signingInfo.getSigningCertificateHistory();
                if (signers != null) {
                    for (Signature s : signers) {
                        signatures.add(ByteBuffer.wrap(dg.digest(s.toByteArray())));
                    }
                }
            }
        }
        ASN1Encodable[] signaturesAA = new ASN1Encodable[signatures.size()];
        int i = 0;
        for (ByteBuffer d : signatures) {
            signaturesAA[i++] = new DEROctetString(d.array());
        }
        ASN1Encodable[] applicationIdAA = new ASN1Encodable[2];
        applicationIdAA[0] = new DERSet(packageInfoList.toArray(new ASN1Encodable[0]));
        applicationIdAA[1] = new DERSet(signaturesAA);
        return new DEROctetString(new DERSequence(applicationIdAA).getEncoded());
    }
}