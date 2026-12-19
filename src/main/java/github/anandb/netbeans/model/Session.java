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
        return builder().id(id).title(title).cwd(effectiveCwd).parentID(parentID)
                .updatedAt(effectiveUpdatedAt).mcpServers(mcpServers)
                .configOptions(configOptions).models(models).modes(modes).build();
    }

    /** Starts a builder; every field defaults to {@code null}. */
    public static Builder builder() {
        return new Builder();
    }

    /** Starts a builder pre-filled with this session's fields. */
    public Builder toBuilder() {
        return new Builder().id(id).title(title).cwd(cwd).parentID(parentID)
                .updatedAt(updatedAt).mcpServers(mcpServers).configOptions(configOptions)
                .models(models).modes(modes);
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
        return toBuilder().models(models).modes(modes).build();
    }

    /** Creates a copy with {@code updatedAt} replaced. */
    public Session withUpdatedAt(String newUpdatedAt) {
        return toBuilder().updatedAt(newUpdatedAt).build();
    }

    /** Fluent builder for {@link Session}; unset fields stay {@code null}. */
    public static final class Builder {
        private String id;
        private String title;
        private String cwd;
        private String parentID;
        private String updatedAt;
        private List<Object> mcpServers;
        private List<SessionConfigOption> configOptions;
        private ModelsInfo models;
        private ModesInfo modes;

        private Builder() {
        }

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder cwd(String cwd) {
            this.cwd = cwd;
            return this;
        }

        public Builder parentID(String parentID) {
            this.parentID = parentID;
            return this;
        }

        public Builder updatedAt(String updatedAt) {
            this.updatedAt = updatedAt;
            return this;
        }

        public Builder mcpServers(List<Object> mcpServers) {
            this.mcpServers = mcpServers;
            return this;
        }

        public Builder configOptions(List<SessionConfigOption> configOptions) {
            this.configOptions = configOptions;
            return this;
        }

        public Builder models(ModelsInfo models) {
            this.models = models;
            return this;
        }

        public Builder modes(ModesInfo modes) {
            this.modes = modes;
            return this;
        }

        public Session build() {
            return new Session(id, title, cwd, parentID, updatedAt,
                    mcpServers, configOptions, models, modes);
        }
    }
}