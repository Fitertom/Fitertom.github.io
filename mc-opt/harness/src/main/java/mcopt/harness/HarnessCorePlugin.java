package mcopt.harness;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;

import java.util.Map;

/**
 * Coremod entry point. Registers the transformer that makes the game deterministic
 * (seeded randomness) and lets the server tick as fast as possible.
 * Sorting index > 1000 so we see deobfuscated (SRG) names in production.
 */
@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1001)
@IFMLLoadingPlugin.TransformerExclusions({"mcopt.harness."})
@IFMLLoadingPlugin.Name("mcopt-harness")
public class HarnessCorePlugin implements IFMLLoadingPlugin {
    @Override
    public String[] getASMTransformerClass() {
        return new String[]{"mcopt.harness.HarnessTransformer"};
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
