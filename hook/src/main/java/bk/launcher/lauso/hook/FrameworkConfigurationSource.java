package bk.launcher.lauso.hook;

import android.content.SharedPreferences;

import bk.launcher.lauso.ConfigurationClient;
import bk.launcher.lauso.ConfigurationContract;

/** Reads the module's framework-owned distribution copy without starting its application. */
final class FrameworkConfigurationSource implements ConfigurationClient.Source {
    interface PreferencesProvider {
        SharedPreferences open() throws Exception;
    }

    private final PreferencesProvider provider;
    private SharedPreferences preferences;
    // Framework implementations may retain weak listeners, so keep this for the process lifetime.
    private SharedPreferences.OnSharedPreferenceChangeListener listener;

    FrameworkConfigurationSource(PreferencesProvider provider) {
        this.provider = provider;
    }

    @Override
    public void subscribe(Runnable changed) throws Exception {
        if (listener != null) return;
        SharedPreferences candidate = provider.open();
        if (candidate == null) throw new IllegalStateException("Framework configuration unavailable");
        SharedPreferences.OnSharedPreferenceChangeListener observer = (source, key) -> {
            if (key == null || ConfigurationContract.REMOTE_SNAPSHOT_KEY.equals(key)) changed.run();
        };
        try {
            candidate.registerOnSharedPreferenceChangeListener(observer);
        } catch (RuntimeException failure) {
            try {
                candidate.unregisterOnSharedPreferenceChangeListener(observer);
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        preferences = candidate;
        listener = observer;
    }

    @Override
    public String read() throws Exception {
        SharedPreferences current = preferences == null ? provider.open() : preferences;
        if (current == null) throw new IllegalStateException("Framework configuration unavailable");
        String json = current.getString(ConfigurationContract.REMOTE_SNAPSHOT_KEY, null);
        if (json == null) throw new IllegalStateException("Confirmed configuration has not been published");
        return json;
    }
}
