package github.anandb.netbeans.support;

import java.io.File;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretPathsTest {

    @Test
    void credentialFilesAndDirectoriesAreSecret(@TempDir File project) {
        for (String path : new String[]{
                ".env", ".env.local", ".envrc", ".envrc.local", ".dev.vars", ".netrc", ".npmrc", ".git-credentials",
                "id_rsa", "id_ed25519_sk", "id_ecdsa_sk", "server.pem", "server.key", "app.p12", "app.jks", "app.p8", "passwords.kdbx",
                "credentials", "credentials.json", "credentials.yml.enc", "secrets.yml", "secrets.yaml", "secret.yml", "secret.yaml", "secrets.json",
                ".pgpass", ".my.cnf", ".mylogin.cnf", ".s3cfg", ".boto", ".terraformrc", "terraform.rc",
                "terraform.tfvars", "prod.tfvars", "terraform.tfvars.json", "terraform.tfstate", "terraform.tfstate.backup",
                ".terraform.tfstate.lock.info", ".dockercfg", ".vault-token",
                ".ssh/config", ".aws/credentials", ".kube/config", ".docker/config.json"}) {
            assertTrue(SecretPaths.isSecret(new File(project, path).getPath()), path);
        }
    }

    @Test
    void ordinaryFilesAndTemplatesAreNotSecret(@TempDir File project) {
        for (String path : new String[]{
                "src/Main.java", "pom.xml", ".gitignore", "README.md",
                "id_rsa.pub", "server.pem.pub", ".env.example", ".env.sample", ".env.template",
                ".envrc.example", ".envrc.sample", ".envrc.template"}) {
            assertFalse(SecretPaths.isSecret(new File(project, path).getPath()), path);
        }
        assertFalse(SecretPaths.isSecret(null));
    }
}
