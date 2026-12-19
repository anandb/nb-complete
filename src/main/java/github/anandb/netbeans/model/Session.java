package github.anandb.netbeans.model;

import java.io.File;
import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Session(
    @JsonProperty("sessionId") String id,
    String title,
    String cwd,
    String parentID,
    @JsonProperty("updatedAt") String updatedAt,
    List<Object> mcpServers,
    List<SessionConfigOption> configOptions,
    ModelsInfo models,
    ModesInfo modes
) {
    /**
     * Deserializes a session from JSON, accepting snake_case aliases for {@code updatedAt}
     * and falling back to {@code createdAt}/{@code created_at} only when {@code updatedAt}
     * is absent or blank. Legacy payloads with {@code directory} use it only when {@code cwd}
     * is absent.
     */
    @JsonCreator
    public static Session fromJson(
            @JsonProperty("sessionId") String id,
            @JsonProperty("title") String title,
            @JsonProperty("cwd") String cwd,
            @JsonProperty("directory") String directory,
            @JsonProperty("parentID") String parentID,
            @JsonProperty("updatedAt")
            @JsonAlias({"updated_at", "lastUpdatedAt", "last_updated_at"}) String updatedAt,
            @JsonProperty("createdAt")
            @JsonAlias({"created_at"}) String createdAt,
            @JsonProperty("mcpServers") List<Object> mcpServers,
            @JsonProperty("configOptions") List<SessionConfigOption> configOptions,
            @JsonProperty("models") ModelsInfo models,
            @JsonProperty("modes") ModesInfo modes) {
        String effectiveUpdatedAt = !StringUtils.isBlank(updatedAt) ? updatedAt : createdAt;
        String effectiveCwd = cwd != null ? cwd : directory;
        return new Session(id, title, effectiveCwd, parentID, effectiveUpdatedAt,
                mcpServers, configOptions, models, modes);
    }

    public String effectiveDirectory() {
        return cwd();
    }

    public String projectName() {
        String dir = effectiveDirectory();
        if (StringUtils.isBlank(dir)) {
            return null;
        }
        return new File(dir).getName();
    }

    /** Creates a copy with models and modes filled in. */
    public Session withModelsAndModes(ModelsInfo models, ModesInfo modes) {
        return new Session(id, title, cwd, parentID, updatedAt,
                mcpServers, configOptions, models, modes);
    }

    /** Creates a copy with {@code updatedAt} replaced. */
    public Session withUpdatedAt(String newUpdatedAt) {
        return new Session(id, title, cwd, parentID, newUpdatedAt,
                mcpServers, configOptions, models, modes);
    }
}