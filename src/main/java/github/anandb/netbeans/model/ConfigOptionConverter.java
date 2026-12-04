package github.anandb.netbeans.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts the structured {@code models}/{@code modes} fields of a session
 * response into the {@code SessionConfigOption} list used by
 * {@code ConfigPanelController}.
 */
public final class ConfigOptionConverter {

    private ConfigOptionConverter() {}

    /**
     * Converts models and modes from a Session into SessionConfigOption list.
     * Returns null if both models and modes are null.
     */
    public static List<SessionConfigOption> fromModelsAndModes(ModelsInfo models, ModesInfo modes) {
        if (models == null && modes == null) {
            return null;
        }

        List<SessionConfigOption> options = new ArrayList<>();

        String currentModel = models == null ? null : models.currentModelId();
        if (models != null && (models.availableModels() != null || !isBlank(currentModel))) {
            List<SessionConfigSelectOption> modelOptions = new ArrayList<>();
            if (models.availableModels() != null) {
                for (AvailableModel m : models.availableModels()) {
                    modelOptions.add(new SessionConfigSelectOption(m.modelId(), m.name(), m.description()));
                }
            }
            // ACP does not require currentModelId to appear in availableModels (a harness
            // may list only what it can offer). Keep the running model in the combo, or it
            // falls back to the first row and names a model the session is not using.
            if (!isBlank(currentModel)
                    && modelOptions.stream().noneMatch(o -> currentModel.equals(o.value()))) {
                modelOptions.add(new SessionConfigSelectOption(
                        currentModel, modelDisplayName(currentModel), null));
            }
            options.add(new SessionConfigOption(
                    "model",
                    "Model",
                    "Select the AI model",
                    "model",
                    "select",
                    currentModel,
                    modelOptions));
        }

        if (modes != null && modes.availableModes() != null) {
            List<SessionConfigSelectOption> modeOptions = modes.availableModes().stream()
                    .map(m -> new SessionConfigSelectOption(m.id(), m.name(), m.description()))
                    .toList();
            options.add(new SessionConfigOption(
                    "mode",
                    "Mode",
                    "Select the agent mode",
                    "mode",
                    "select",
                    modes.currentModeId(),
                    modeOptions));
        }

        return options.isEmpty() ? null : options;
    }

    /** Display name for a current model the harness listed without one: the id after its
     *  provider qualifier ({@code provider:model}, {@code custom:name:model}). */
    private static String modelDisplayName(String modelId) {
        int sep = modelId.lastIndexOf(':');
        String tail = sep >= 0 && sep < modelId.length() - 1 ? modelId.substring(sep + 1) : modelId;
        return tail.isBlank() ? modelId : tail;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
