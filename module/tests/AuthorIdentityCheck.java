package org.ysm.bedrock;

import java.io.File;
import java.io.IOException;
import org.json.JSONObject;

/** Run with a formats library and the unmodified CC0 default and default_boy author folders. */
public final class AuthorIdentityCheck {
    private static void same(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    public static void main(String[] args) throws Exception {
        System.load(new File(args[0]).getAbsolutePath());
        File samples = new File(args[1]), temp = new File(args[2]);
        same("hash:3e141a2bfcf9ab636ca5604a534a456935e377a4af8eb067087e92f4ec4f2317",
                AuthorModelIdentity.read(new File(samples, "default_boy"), temp));
        same("hash:338310215d8359679896e400b294ed8cc8f1b9813f928a492fabfd5783151309",
                AuthorModelIdentity.read(new File(samples, "default"), temp));
        same("owner/name@1.0.0-rc.12+sha.123", AuthorModelIdentity.declaredId(new JSONObject()
                .put("owner", "owner").put("name", "name").put("sem-ver", "1.0.0-rc.12+sha.123")));
        try {
            AuthorModelIdentity.declaredId(new JSONObject().put("name", "bad"));
            throw new AssertionError("Partial named declaration accepted");
        } catch (IOException expected) {}
        try {
            AuthorModelIdentity.declaredId(new JSONObject()
                    .put("owner", "a").put("name", "b").put("sem-ver", "1.0.0-01"));
            throw new AssertionError("Invalid numeric prerelease accepted");
        } catch (IOException expected) {}
        if (args.length == 4) {
            // Exact hashOnlyScanReadsTheParseResourceSetWithoutBuildingAssets fixture
            // from ModelParserTest at 3ec7068, including its text block's final LF.
            same("hash:00cd2c4e719158b0e90baa0f17ddedbf2f67f772a4788f0631a0fe19d1edc74e",
                    AuthorModelIdentity.read(new File(args[3]), temp));
        }
        System.out.println("PASS author ModelId canonical roles, both real samples and named declarations");
    }
}
