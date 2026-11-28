package vn.petclinic.customers;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class WorkspaceContext {
    static final String MAIN_CLINIC = "00000000000000000000000000000000";
    static final String HEADER = "X-Petclinic-Workspace";
    private static final ThreadLocal<String> ACTIVE = new ThreadLocal<>();

    private WorkspaceContext() {}

    static String current() { return ACTIVE.get(); }
    static void enter(String workspace) { ACTIVE.set(workspace); }
    static void clear() { ACTIVE.remove(); }

    static boolean valid(String workspace) {
        return workspace != null && workspace.matches("[a-f0-9]{32}");
    }

    static String key(byte[] secret, String workspace) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(("petclinic-workspace:" + workspace)
                    .getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Cannot authenticate workspace", error);
        }
    }
}
