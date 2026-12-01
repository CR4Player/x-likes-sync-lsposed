package com.gdlm.xlikessync;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Framework-widget settings screen for NAS sync, status inspection, and like.js import. */
public class SettingsActivity extends Activity {

    private static final int REQ_OPEN_LIKE_JS = 1001;

    private static final String[] INTERVAL_LABELS = {
            "每 15 分钟自动同步",
            "每 30 分钟自动同步（推荐）",
            "每 60 分钟自动同步",
            "仅手动同步",
    };
    private static final int[] INTERVAL_VALUES = {15, 30, 60, 0};

    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    private SharedPreferences prefs;
    private SharedPreferences stats;

    private TextView statusCardText;
    private EditText serverUrlInput;
    private EditText tokenInput;
    private Button syncBtn;
    private Button forceSyncBtn;
    private Button importBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        BridgeVisibility.grant(this);
        prefs = Config.prefs(this);
        stats = Config.statsPrefs(this);
        setTitle(R.string.app_name);
        setContentView(buildLayout());
        refreshStatusView();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatusView();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdownNow();
    }

    private View buildLayout() {
        int pad = dp(18);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(section("运行状态"));
        statusCardText = new TextView(this);
        statusCardText.setTextSize(13);
        statusCardText.setBackgroundColor(Color.parseColor("#161B22"));
        statusCardText.setTextColor(Color.parseColor("#E6EDF3"));
        statusCardText.setPadding(dp(12), dp(12), dp(12), dp(12));
        statusCardText.setTypeface(Typeface.MONOSPACE);
        root.addView(statusCardText);

        Button refreshBtn = makeButton("刷新状态", false);
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshStatusView();
                toast("状态已刷新");
            }
        });
        root.addView(refreshBtn, rowMarginTop(8));

        root.addView(section("NAS 同步配置"));
        root.addView(label("gallery-dl-manager 地址（例如 http://192.168.1.10:8766）"));
        serverUrlInput = new EditText(this);
        serverUrlInput.setSingleLine(true);
        serverUrlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        serverUrlInput.setHint("http://nas-ip:8766");
        serverUrlInput.setText(prefs.getString(Config.K_SERVER_URL, ""));
        root.addView(serverUrlInput);

        root.addView(label("同步 Token（对应设置页中的 twitter_sync_token）"));
        tokenInput = new EditText(this);
        tokenInput.setSingleLine(true);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        tokenInput.setHint("输入 Bearer Token");
        tokenInput.setText(prefs.getString(Config.K_SYNC_TOKEN, ""));
        root.addView(tokenInput);

        LinearLayout btnRow1 = new LinearLayout(this);
        btnRow1.setOrientation(LinearLayout.HORIZONTAL);
        Button saveBtn = makeButton("保存配置", true);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveConnectionInputs();
                toast("NAS 配置已保存");
                refreshStatusView();
            }
        });
        syncBtn = makeButton("立即同步", false);
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSync(false);
            }
        });
        btnRow1.addView(saveBtn, weightParams());
        btnRow1.addView(syncBtn, weightParamsWithLeft(8));
        root.addView(btnRow1, rowMarginTop(8));

        LinearLayout btnRow2 = new LinearLayout(this);
        btnRow2.setOrientation(LinearLayout.HORIZONTAL);
        forceSyncBtn = makeButton("强制全量同步", false);
        forceSyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSync(true);
            }
        });
        importBtn = makeButton("导入本地 like.js", false);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLikeJsPicker();
            }
        });
        btnRow2.addView(forceSyncBtn, weightParams());
        btnRow2.addView(importBtn, weightParamsWithLeft(8));
        root.addView(btnRow2, rowMarginTop(6));

        root.addView(section("行为开关"));
        root.addView(switchRow(Config.K_ENABLED, "启用红心状态修正", true,
                "拦截 X GraphQL 响应，将命中本地归档的推文修正为已点赞状态（原生红心）。"));
        root.addView(switchRow(Config.K_GUARD_UNFAVORITE, "保护历史归档点赞，拦截误取消", true,
                "当点击被本模块补亮的红心触发 UnfavoriteMutation 时，拦截请求防止误删远端记录。"));
        root.addView(switchRow(Config.K_PUSH_LIKES, "新点赞自动回传 NAS", true,
                "在 X App 内正常点赞后写入本地缓存，并自动 POST 到 NAS；离线时自动排队补传。"));
        root.addView(switchRow(Config.K_SHOW_TOAST, "拦截误取消时弹出提示", true,
                "触发误取消保护时通过 Toast 提示原因。"));

        root.addView(intervalRadioGroup());

        root.addView(section("应用控制"));
        Button restartXBtn = makeButton("强停重启 X (com.twitter.android)", false);
        restartXBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restartXApp();
            }
        });
        root.addView(restartXBtn, rowMarginTop(4));

        TextView guide = new TextView(this);
        guide.setText(
                "使用说明：\n"
                        + "1. 在 LSPosed 管理器中启用「X 永久红心同步」，作用域仅勾选 X (com.twitter.android)。\n"
                        + "2. 本模块工作在 OkHttp/GraphQL 层，与 Re:X（界面美化）和 XBlocker（时间线过滤）互补共存，无需禁用它们。\n"
                        + "3. 填写 gallery-dl-manager 地址与 Token 后点击「立即同步」，然后重启一次 X 即可生效。"
        );
        guide.setTextSize(12);
        guide.setTextColor(Color.GRAY);
        guide.setPadding(0, dp(14), 0, dp(24));
        root.addView(guide);

        return scroll;
    }

    private void saveConnectionInputs() {
        String url = Config.normalizeServerUrl(serverUrlInput.getText().toString());
        String tok = tokenInput.getText().toString().trim();
        serverUrlInput.setText(url);
        tokenInput.setText(tok);
        prefs.edit()
                .putString(Config.K_SERVER_URL, url)
                .putString(Config.K_SYNC_TOKEN, tok)
                .apply();
    }

    private void runSync(final boolean force) {
        saveConnectionInputs();
        setBusy(true);
        bg.execute(new Runnable() {
            @Override
            public void run() {
                final NasSyncClient.SyncResult res = NasSyncClient.syncNow(SettingsActivity.this, force);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatusView();
                        toast(res.message);
                    }
                });
            }
        });
    }

    private void openLikeJsPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_OPEN_LIKE_JS);
        } catch (Throwable t) {
            toast("无法打开文件选择器: " + t.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_OPEN_LIKE_JS || resultCode != RESULT_OK || data == null) {
            return;
        }
        final Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        saveConnectionInputs();
        setBusy(true);
        bg.execute(new Runnable() {
            @Override
            public void run() {
                String text = readUriText(uri);
                Set<Long> ids = IdStore.parseLikeJsText(text);
                final NasSyncClient.SyncResult res =
                        NasSyncClient.importLocalIds(SettingsActivity.this, ids, true);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatusView();
                        toast(res.message);
                    }
                });
            }
        });
    }

    private String readUriText(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return "";
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private void setBusy(boolean busy) {
        syncBtn.setEnabled(!busy);
        forceSyncBtn.setEnabled(!busy);
        importBtn.setEnabled(!busy);
    }

    private void restartXApp() {
        bg.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                String[] cmds = {
                        "su -c am force-stop " + Config.TARGET_PKG,
                        "am force-stop " + Config.TARGET_PKG,
                };
                for (String cmd : cmds) {
                    try {
                        Process p = new ProcessBuilder("/system/bin/sh", "-c", cmd)
                                .redirectErrorStream(true).start();
                        if (p.waitFor() == 0) {
                            ok = true;
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                final boolean success = ok;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (success) {
                            toast("已强制停止 X，可重新打开");
                        } else {
                            toast("自动停止失败（未授予 root 权限），请手动划掉 X 重开");
                        }
                    }
                });
            }
        });
    }

    private void refreshStatusView() {
        boolean hookActive = stats.getBoolean(Config.S_HOOK_ACTIVE, false);
        String xVer = stats.getString(Config.S_X_VERSION, "-");
        String target = stats.getString(Config.S_HOOK_TARGET, "-");
        long scanned = stats.getLong(Config.S_RESPONSES_SCANNED, 0L);
        long patched = stats.getLong(Config.S_TWEETS_PATCHED, 0L);
        long blocked = stats.getLong(Config.S_UNFAV_BLOCKED, 0L);
        long pushed = stats.getLong(Config.S_LIKES_PUSHED, 0L);
        int patchedCache = stats.getInt(Config.S_PATCHED_CACHE_SIZE, 0);
        String lastErr = stats.getString(Config.S_LAST_ERROR, "");
        long hbTs = stats.getLong(Config.S_LAST_HEARTBEAT_TS, 0L);

        int idsCount = prefs.getInt(Config.K_IDS_COUNT, 0);
        long idsVer = prefs.getLong(Config.K_IDS_VERSION, 0L);
        long lastSyncTs = prefs.getLong(Config.K_LAST_SYNC_TS, 0L);
        String lastSyncStatus = prefs.getString(Config.K_LAST_SYNC_STATUS, "尚未同步");
        int pendingCount = Config.getPendingPushIds(prefs).size();

        StringBuilder sb = new StringBuilder();
        sb.append("Hook 状态: ").append(hookActive ? "已注入 X" : "未检测到注入（请在 LSPosed 启用并重启 X）").append('\n');
        sb.append("X 版本: ").append(xVer).append(" | Hook: ").append(target).append('\n');
        sb.append("最近心跳: ").append(formatTs(hbTs)).append('\n');
        sb.append("本次/累计统计: 扫描响应 ").append(scanned)
                .append(" | 补亮推文 ").append(patched)
                .append(" | 拦截误取消 ").append(blocked)
                .append(" | 回传新赞 ").append(pushed).append('\n');
        sb.append("保护集合缓存: ").append(patchedCache).append(" 条\n");
        sb.append("本地归档 ID: ").append(idsCount).append(" 条 (v").append(idsVer).append(")")
                .append(" | 待补传: ").append(pendingCount).append(" 条\n");
        sb.append("上次同步: ").append(formatTs(lastSyncTs)).append(" | ").append(lastSyncStatus);
        if (lastErr != null && !lastErr.isEmpty()) {
            sb.append("\n最近错误: ").append(lastErr);
        }
        statusCardText.setText(sb.toString());
    }

    private String formatTs(long ts) {
        if (ts <= 0L) {
            return "无";
        }
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(new Date(ts));
    }

    private TextView section(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTextColor(Color.parseColor("#A855F7"));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(18), 0, dp(6));
        return tv;
    }

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Color.GRAY);
        tv.setPadding(0, dp(6), 0, dp(2));
        return tv;
    }

    private View switchRow(final String key, String title, boolean defVal, String summary) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, dp(8));

        Switch sw = new Switch(this);
        sw.setText(title);
        sw.setTextSize(15);
        sw.setChecked(prefs.getBoolean(key, defVal));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                prefs.edit().putBoolean(key, isChecked).apply();
                toast("已保存（X 将在约 30 秒内热更新配置）");
            }
        });
        box.addView(sw);

        TextView sum = new TextView(this);
        sum.setText(summary);
        sum.setTextSize(12);
        sum.setTextColor(Color.GRAY);
        sum.setPadding(dp(4), dp(2), 0, 0);
        box.addView(sum);
        return box;
    }

    private View intervalRadioGroup() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(10), 0, dp(6));

        TextView head = new TextView(this);
        head.setText("后台自动同步间隔");
        head.setTextSize(15);
        box.addView(head);

        int current = prefs.getInt(Config.K_SYNC_INTERVAL_MIN, 30);
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        for (int i = 0; i < INTERVAL_LABELS.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(INTERVAL_LABELS[i]);
            rb.setTextSize(14);
            rb.setId(100 + i);
            rb.setTag(Integer.valueOf(INTERVAL_VALUES[i]));
            if (INTERVAL_VALUES[i] == current) {
                rb.setChecked(true);
            }
            group.addView(rb);
        }
        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup g, int checkedId) {
                View v = g.findViewById(checkedId);
                if (v != null && v.getTag() instanceof Integer) {
                    int val = ((Integer) v.getTag()).intValue();
                    prefs.edit().putInt(Config.K_SYNC_INTERVAL_MIN, val).apply();
                    toast("自动同步间隔已更新");
                }
            }
        });
        box.addView(group);
        return box;
    }

    private Button makeButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        if (primary) {
            b.setBackgroundColor(Color.parseColor("#7E22CE"));
            b.setTextColor(Color.WHITE);
        }
        return b;
    }

    private LinearLayout.LayoutParams rowMarginTop(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private LinearLayout.LayoutParams weightParams() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams weightParamsWithLeft(int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(leftDp);
        return lp;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
