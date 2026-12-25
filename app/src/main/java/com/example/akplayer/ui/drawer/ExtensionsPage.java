package com.example.akplayer.ui.drawer;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.Gravity;
import android.view.View;

import com.example.akplayer.app.HostComponent;
import com.example.akplayer.app.ScreenHost;
import com.example.akplayer.online.ExtensionManager;
import com.example.akplayer.online.StreamResolver;
import com.example.akplayer.ui.Palette;
import com.example.akplayer.ui.PlayerIcon;
import com.example.akplayer.ui.RefreshSpinner;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/** Extension controls drawn with the app's existing drawer, rows, and palette. */
public final class ExtensionsPage extends HostComponent {
    private static final long CATALOG_MAX_AGE_MS = 6L * 60 * 60 * 1000;
    private List<ExtensionManager.CatalogEntry> catalog = new ArrayList<>();
    private boolean loading;

    public ExtensionsPage(ScreenHost host) {
        super(host);
    }

    public void show() {
        LinearLayout page = host.drawers.page("EXTENSIONS", host.settings::reopen);
        settingRow(page, "Add repository", "Connect a community extension source", this::addRepositoryPage);
        if (catalog.isEmpty() && !loading) {
            List<ExtensionManager.CatalogEntry> cached = ExtensionManager.cachedCatalog();
            if (!cached.isEmpty()) catalog = cached;
        }
        render(page);
        if (!loading && !ExtensionManager.repositories().isEmpty()
                && (catalog.isEmpty() || ExtensionManager.catalogCacheAgeMs() > CATALOG_MAX_AGE_MS))
            refreshCatalog();
    }

    private void render(LinearLayout page) {
        List<ExtensionManager.InstalledExtension> installed = ExtensionManager.installed();
        section(page, "Installed extensions", null, null);
        if (installed.isEmpty()) message(page, "Extensions you install will appear here.");
        for (ExtensionManager.InstalledExtension extension : installed)
            settingRow(page, extension.getName(), extensionSummary(extension), () -> extensionPage(extension));

        List<ExtensionManager.Repository> repositories = ExtensionManager.repositories();
        section(page, "Repositories", null, null);
        if (repositories.isEmpty()) message(page, "Add a repository to browse community extensions.");
        for (ExtensionManager.Repository repository : repositories)
            settingRow(page, repository.getName(), repository.getUrl(), () -> repositoryPage(repository));

        List<ExtensionManager.CatalogEntry> available = new ArrayList<>();
        for (ExtensionManager.CatalogEntry entry : catalog) {
            ExtensionManager.InstalledExtension current = findInstalled(entry.getId());
            if (current != null && current.getVersion().equals(entry.getVersion())) continue;
            available.add(entry);
        }
        section(page, "Available extensions", null, null);
        if (loading && catalog.isEmpty()) ui.add(page, host.skeletons.skeletonList(5), -1, -2);
        else if (!loading && catalog.isEmpty()) message(page, repositories.isEmpty() ? "Add a repository to browse extensions." : "No extensions found in these repositories.");
        else if (!loading && available.isEmpty()) message(page, "All available extensions are installed.");
        for (ExtensionManager.CatalogEntry entry : available) {
            ExtensionManager.InstalledExtension current = findInstalled(entry.getId());
            settingRow(page, entry.getName(), catalogSummary(entry, current), () -> catalogPage(entry));
        }
    }

    private String extensionSummary(ExtensionManager.InstalledExtension extension) {
        if (!extension.getEnabled()) return "Disabled";
        String features = capabilities(extension);
        return features.isEmpty() ? "Enabled" : features;
    }

    private String catalogSummary(ExtensionManager.CatalogEntry entry, ExtensionManager.InstalledExtension current) {
        if (!entry.getSupported()) return "Unsupported format";
        if (current == null) return "Available";
        if (current.getVersion().equals(entry.getVersion())) return "Installed";
        return "Update available";
    }

    private ExtensionManager.InstalledExtension findInstalled(String id) {
        for (ExtensionManager.InstalledExtension extension : ExtensionManager.installed())
            if (extension.getId().equals(id)) return extension;
        return null;
    }

    private void extensionPage(ExtensionManager.InstalledExtension extension) {
        if (extension == null) {
            show();
            return;
        }
        LinearLayout page = host.drawers.page(extension.getName(), this::show);
        if (extension.getDescription() != null && !extension.getDescription().isEmpty())
            info(page, extension.getDescription());
        settingRow(page, "Enabled", extension.getEnabled() ? "On" : "Off", () -> run(() -> {
            ExtensionManager.setEnabled(extension.getId(), !extension.getEnabled());
            return null;
        }, ignored -> {
            providerChanged();
            extensionPage(findInstalled(extension.getId()));
        }));
        section(page, "Supported features", null, null);
        for (String capability : new String[]{"search", "stream", "lyrics"}) {
            if (extension.supports(capability)) settingRow(page, capabilityLabel(capability), featureDescription(capability), null);
        }
        if (extension.getEnabled()) addPriorityControls(page, extension);
        section(page, "Manage", null, null);
        settingRow(page, "Remove extension", "Uninstalls this extension and clears its data", () -> run(() -> {
            ExtensionManager.remove(extension.getId());
            return null;
        }, ignored -> {
            providerChanged();
            show();
        }));
    }

    private void catalogPage(ExtensionManager.CatalogEntry entry) {
        LinearLayout page = host.drawers.page(entry.getName(), this::show);
        if (entry.getDescription() != null && !entry.getDescription().isEmpty()) info(page, entry.getDescription());
        settingRow(page, "Version", entry.getVersion(), null);
        settingRow(page, "Repository", repositoryName(entry.getRepoUrl()), null);
        if (entry.getScriptPackage()) settingRow(page, "Package", "SpotiFLAC extension", null);
        ExtensionManager.InstalledExtension current = findInstalled(entry.getId());
        if (!entry.getSupported()) {
            message(page, "This extension package format is not supported.");
        } else if (current != null && current.getVersion().equals(entry.getVersion())) {
            message(page, "This version is already installed.");
        } else {
            String action = current == null ? "Install extension" : "Update extension";
            settingRow(page, action, current == null ? "Adds this provider to your app" : "Install version " + entry.getVersion(), () -> run(() -> {
                ExtensionManager.install(entry);
                return null;
            }, ignored -> {
                providerChanged();
                show();
            }));
        }
    }

    private void repositoryPage(ExtensionManager.Repository repository) {
        LinearLayout page = host.drawers.page(repository.getName(), this::show);
        info(page, repository.getUrl());
        settingRow(page, "Remove repository", "Stops showing extensions from this source", () -> run(() -> {
            ExtensionManager.removeRepository(repository.getUrl());
            return null;
        }, ignored -> {
            catalog.removeIf(entry -> entry.getRepoUrl().equals(repository.getUrl()));
            show();
        }));
    }

    private void addPriorityControls(LinearLayout page, ExtensionManager.InstalledExtension extension) {
        section(page, "Provider priority", "Higher sources are tried first", null);
        for (String capability : new String[]{"search", "stream", "lyrics"}) {
            if (!extension.supports(capability)) continue;
            List<String> order = ExtensionManager.priority(capability);
            int index = order.indexOf(extension.getId());
            LinearLayout controls = ui.row();
            controls.setPadding(ui.dp(24), 0, ui.dp(12), 0);
            controls.setBackground(ui.pressable());
            LinearLayout texts = ui.column();
            TextView label = ui.text(capabilityLabel(capability) + " source order", 14, Palette.WHITE);
            texts.addView(label);
            TextView position = ui.text((index + 1) + " of " + order.size() + "  -  higher is tried first", 12, Palette.MUTED);
            texts.addView(position);
            controls.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            PlayerIcon up = ui.compactIcon("back", index > 0, () -> reorder(capability, extension.getId(), -1), "Move up");
            ui.add(controls, up, 36, 48);
            PlayerIcon down = ui.compactIcon("next_small", index >= 0 && index < order.size() - 1, () -> reorder(capability, extension.getId(), 1), "Move down");
            ui.add(controls, down, 36, 48);
            ui.add(page, controls, -1, 60);
            ui.divider(page);
        }
    }

    private void reorder(String capability, String id, int delta) {
        ExtensionManager.movePriority(capability, id, delta);
        providerChanged();
        extensionPage(findInstalled(id));
    }

    private void providerChanged() {
        host.searchCache.clear();
        StreamResolver.forgetAll();
    }

    private void addRepositoryPage() {
        LinearLayout page = host.drawers.page("ADD REPOSITORY", this::show);
        TextView info = ui.text("Paste an HTTPS repository URL or a direct registry.json link.", 13, Palette.MUTED);
        info.setPadding(ui.dp(24), ui.dp(18), ui.dp(24), ui.dp(14));
        ui.add(page, info, -1, -2);
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextColor(Palette.WHITE);
        input.setHintTextColor(Palette.MUTED);
        input.setTextSize(14);
        input.setHint("https://github.com/owner/repository");
        input.setPadding(ui.dp(14), 0, ui.dp(14), 0);
        input.setBackground(ui.shape(Palette.PANEL, 14));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, ui.dp(48));
        inputParams.setMargins(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(14));
        page.addView(input, inputParams);
        TextView add = ui.pillButton("Add repository", () -> {
            String url = input.getText().toString().trim();
            if (url.isEmpty()) {
                host.toast("Enter a repository URL");
                return;
            }
            run(() -> ExtensionManager.addRepository(url).getName(), name -> {
                host.toast("Added " + name);
                catalog.clear();
                show();
                refreshCatalog();
            });
        });
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, ui.dp(44));
        buttonParams.setMargins(ui.dp(20), 0, ui.dp(20), ui.dp(12));
        page.addView(add, buttonParams);
    }

    private void refreshCatalog() {
        if (loading || ExtensionManager.repositories().isEmpty()) return;
        loading = true;
        host.drawers.cancelTimeout();
        if (catalog.isEmpty()) show();
        run(ExtensionManager::fetchCatalog, result -> {
            catalog = result;
            loading = false;
            show();
        }, e -> {
            loading = false;
            host.toast("Could not refresh repositories");
            show();
        });
    }

    private <T> void run(Callable<T> work, java.util.function.Consumer<T> done) {
        run(work, done, e -> host.toast(e.getMessage() == null ? "Extension action failed" : e.getMessage()));
    }

    private <T> void run(Callable<T> work, java.util.function.Consumer<T> done, java.util.function.Consumer<Exception> failed) {
        host.drawers.cancelTimeout();
        host.async(work, result -> {
            host.drawers.resetTimeout();
            done.accept(result);
        }, e -> {
            failed.accept(e);
            host.drawers.resetTimeout();
        });
    }

    private void settingRow(LinearLayout page, String label, String value, Runnable open) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(24), 0, ui.dp(12), 0);
        if (open != null) row.setBackground(ui.pressable());
        LinearLayout texts = ui.column();
        TextView name = ui.text(label, 15, Palette.WHITE);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        TextView valueText = ui.text(value == null ? "" : value, 13, Palette.MUTED);
        valueText.setSingleLine();
        valueText.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(valueText);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (open != null) {
            PlayerIcon chevron = ui.compactIcon("next_small", false, () -> {}, "Open");
            chevron.setClickable(false);
            chevron.setFocusable(false);
            ui.add(row, chevron, 32, 48);
            row.setOnClickListener(v -> open.run());
        }
        ui.add(page, row, -1, 68);
        ui.divider(page);
    }

    private void section(LinearLayout page, String title, String detail, Runnable refreshAction) {
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(22), ui.dp(8), ui.dp(12), 0);
        TextView name = ui.text(title, 15, Palette.MUTED);
        name.setTypeface(null, Typeface.BOLD);
        name.setLetterSpacing(.04f);
        row.addView(name, new LinearLayout.LayoutParams(0, ui.dp(40), 1));
        if (detail != null) {
            TextView count = ui.text(detail, 11, Palette.MUTED);
            count.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
            ui.add(row, count, -2, 40);
        }
        if (refreshAction != null) {
            final PlayerIcon[] refreshRef = new PlayerIcon[1];
            refreshRef[0] = ui.iconAt("refresh", 1.1f, () -> {
                if (!loading) {
                    RefreshSpinner.spin(refreshRef[0], false);
                    refreshAction.run();
                }
            }, "Refresh extensions");
            PlayerIcon refresh = refreshRef[0];
            refresh.setEnabled(!loading && !ExtensionManager.repositories().isEmpty());
            if (!refresh.isEnabled()) refresh.setAlpha(0.45f);
            ui.add(row, refresh, 40, 40);
        }
        ui.add(page, row, -1, 48);
    }

    private void info(LinearLayout page, String text) {
        TextView view = ui.text(text, 13, Palette.MUTED);
        view.setPadding(ui.dp(24), ui.dp(14), ui.dp(24), ui.dp(12));
        ui.add(page, view, -1, -2);
    }

    private void message(LinearLayout page, String text) {
        TextView view = ui.text(text, 13, Palette.MUTED);
        view.setPadding(ui.dp(24), ui.dp(8), ui.dp(24), ui.dp(12));
        ui.add(page, view, -1, -2);
    }

    private String featureDescription(String capability) {
        return "search".equals(capability) ? "Search songs from this provider"
                : "stream".equals(capability) ? "Resolve and download tracks"
                : "Find synced or plain lyrics";
    }

    private String repositoryName(String url) {
        if (url == null || url.isEmpty()) return "Community repository";
        String value = url.substring(0, url.indexOf('?') < 0 ? url.length() : url.indexOf('?'));
        return value.substring(value.lastIndexOf('/') + 1);
    }

    private String capabilities(ExtensionManager.InstalledExtension extension) {
        ArrayList<String> out = new ArrayList<>();
        if (extension.supports("search")) out.add("Search");
        if (extension.supports("stream")) out.add("Download");
        if (extension.supports("lyrics")) out.add("Lyrics");
        return TextUtils.join("  -  ", out);
    }

    private String capabilityLabel(String capability) {
        return "stream".equals(capability) ? "Download" : "search".equals(capability) ? "Search" : "Lyrics";
    }
}
