package com.lonie.walker;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.lonie.walker.service.LonieWalkerService;
import com.lonie.walker.utils.PermissionUtils;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private ClipboardManager clipboard;
    private BroadcastReceiver locationReceiver;

    private static final String PREFS_NAME = "LonieWalkerPrefs";
    private static final String KEY_SAVED_LIST = "saved_location_list";

    private EditText etLat, etLon, etName;
    private Button btnStart;
    private List<LocationItem> savedLocations = new ArrayList<>();
    private LocationAdapter adapter;
    private Gson gson = new Gson();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 1. 初始化 UI (原本的代碼...)
        etLat = findViewById(R.id.et_lat);
        etLon = findViewById(R.id.et_lon);
        etName = findViewById(R.id.et_location_name);
        btnStart = findViewById(R.id.btnStart);
        Button btnSave = findViewById(R.id.btn_save_location);
        RecyclerView rvLocations = findViewById(R.id.rv_saved_locations);

        // --- 新增：WebView 初始化 (建議放在 onCreate) ---
        // --- 修改後的 WebView 初始化 ---
        WebView webView = findViewById(R.id.map_webview);
        if (webView != null) {
            webView.getSettings().setJavaScriptEnabled(true);
            // 允許混合內容 (有些地圖圖資是 http 而非 https)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                webView.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            }
            webView.addJavascriptInterface(new WebAppInterface(), "Android");

            // 使用 loadDataWithBaseURL 代替 loadData
            webView.loadDataWithBaseURL("https://unpkg.com/", getMapHtml(), "text/html", "UTF-8", null);
        }
        // 2. 載入資料 & 3. 設定列表 (原本的代碼...)
        loadSavedLocations();
        adapter = new LocationAdapter(savedLocations, item -> {
            etLat.setText(String.valueOf(item.lat));
            etLon.setText(String.valueOf(item.lon));
        });
        rvLocations.setLayoutManager(new LinearLayoutManager(this));
        rvLocations.setAdapter(adapter);
        adapter.setOnItemLongClickListener((item, position) -> showEditOrDeleteDialog(item, position));

        // 4. 剪貼簿監聽邏輯
        clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        clipListener = () -> {
            if (clipboard.hasPrimaryClip()) {
                String text = clipboard.getPrimaryClip().getItemAt(0).getText().toString();
                if (text.contains(",") || (text.contains("http") && text.contains("@"))) {
                    checkClipboardForCoordinates();
                    // 自動跳回
                    Intent intent = new Intent(this, MainActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    startActivity(intent);
                }
            }
        };
        clipboard.addPrimaryClipChangedListener(clipListener);

        // 5. 其他按鈕邏輯...
        btnSave.setOnClickListener(v -> saveCurrentLocation());
        btnStart.setOnClickListener(v -> {
            if (LonieWalkerService.isRunning) {
                stopService(new Intent(MainActivity.this, LonieWalkerService.class));
                btnStart.postDelayed(this::updateStartButtonUI, 200);
            } else {
                checkPermissionsAndStart();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkClipboardForCoordinates();
        updateStartButtonUI();
        checkPermissionsOnStart();
        // 註冊「紀錄當前位置」廣播接收器
        locationReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                double lat = intent.getDoubleExtra("lat", 0.0);
                double lon = intent.getDoubleExtra("lon", 0.0);
                etLat.setText(String.format("%.6f", lat));
                etLon.setText(String.format("%.6f", lon));
                // 彈出對話框讓使用者命名後儲存
                EditText nameInput = new EditText(MainActivity.this);
                nameInput.setHint("輸入地點名稱");
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("紀錄當前位置")
                        .setMessage(String.format("座標：%.6f, %.6f", lat, lon))
                        .setView(nameInput)
                        .setPositiveButton("儲存", (dialog, which) -> {
                            String name = nameInput.getText().toString().trim();
                            if (!name.isEmpty()) {
                                etName.setText(name);
                                saveCurrentLocation();
                            } else {
                                Toast.makeText(MainActivity.this, "請輸入名稱", Toast.LENGTH_SHORT).show();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        };
        LocalBroadcastManager.getInstance(this).registerReceiver(
                locationReceiver, new IntentFilter("com.lonie.walker.RECORD_LOCATION"));
    }

    private void updateStartButtonUI() {
        if (btnStart != null) {
            if (LonieWalkerService.isRunning) {
                btnStart.setText(" 停止 LonieWalker 搖桿");
                btnStart.setBackgroundTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#F44336")));
            } else {
                btnStart.setText(" 啟動 LonieWalker 搖桿");
                btnStart.setBackgroundTintList(null);
            }
        }
    }

    // --- 新增：務必加入 onDestroy 釋放資源 ---
    @Override
    protected void onPause() {
        super.onPause();
        // 離開畫面時取消廣播，避免當 App 在背景時彈出對話框
        if (locationReceiver != null) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(locationReceiver);
            locationReceiver = null;
        }
    }
    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (clipboard != null && clipListener != null) {
            clipboard.removePrimaryClipChangedListener(clipListener);
        }
    }

    private void checkClipboardForCoordinates() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null && clipboard.hasPrimaryClip()) {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                String text = clip.getItemAt(0).getText().toString();

                // --- 格式 1：純數字 (如 22.61, 120.30) ---
                if (text.contains(",") && !text.contains("http")) {
                    String[] parts = text.split(","); // 第一次定義
                    if (parts.length >= 2) {
                        try {
                            etLat.setText(parts[0].trim());
                            etLon.setText(parts[1].trim());
                            Toast.makeText(this, "已自動填入座標", Toast.LENGTH_SHORT).show();
                        } catch (Exception e) { /* 忽略錯誤 */ }
                    }
                }
                // --- 格式 2：Google Maps 網址 (如 https://.../@22.61,120.30...) ---
                else if (text.contains("@") && text.contains("http")) {
                    try {
                        String afterAt = text.split("@")[1];
                        String[] urlParts = afterAt.split(","); // 改用不同的變數名稱避開衝突
                        if (urlParts.length >= 2) {
                            etLat.setText(urlParts[0].trim());
                            etLon.setText(urlParts[1].trim());
                            Toast.makeText(this, "已從網址解析座標", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Exception e) { /* 忽略錯誤 */ }
                }
            }
        }
    }


    private void saveCurrentLocation() {
        String name = etName.getText().toString().trim();
        String latStr = etLat.getText().toString().trim();
        String lonStr = etLon.getText().toString().trim();

        if (name.isEmpty() || latStr.isEmpty() || lonStr.isEmpty()) {
            Toast.makeText(this, "請填寫名稱與座標再儲存", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            double lat = Double.parseDouble(latStr);
            double lon = Double.parseDouble(lonStr);
            savedLocations.add(0, new LocationItem(name, lat, lon));
            saveToPrefs();
            adapter.notifyItemInserted(0);
            etName.setText("");
            Toast.makeText(this, "✅ 地點已收藏", Toast.LENGTH_SHORT).show();
        } catch (NumberFormatException e) {
            Toast.makeText(this, "座標格式錯誤", Toast.LENGTH_SHORT).show();
        }
    }

    private void showEditOrDeleteDialog(LocationItem item, int position) {
        String[] options = {"✔️ 修改", "🗑️ 刪除"};
        new AlertDialog.Builder(this)
                .setTitle(item.name)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        // --- 修改 ---
                        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
                        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
                        layout.setPadding(48, 16, 48, 0);

                        EditText nameEdit = new EditText(this);
                        nameEdit.setHint("地點名稱");
                        nameEdit.setText(item.name);

                        EditText latEdit = new EditText(this);
                        latEdit.setHint("緯度");
                        latEdit.setText(String.valueOf(item.lat));
                        latEdit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);

                        EditText lonEdit = new EditText(this);
                        lonEdit.setHint("經度");
                        lonEdit.setText(String.valueOf(item.lon));
                        lonEdit.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);

                        layout.addView(nameEdit);
                        layout.addView(latEdit);
                        layout.addView(lonEdit);

                        new AlertDialog.Builder(this)
                                .setTitle("修改地點")
                                .setView(layout)
                                .setPositiveButton("儲存", (d2, w2) -> {
                                    String newName = nameEdit.getText().toString().trim();
                                    String newLatStr = latEdit.getText().toString().trim();
                                    String newLonStr = lonEdit.getText().toString().trim();
                                    if (newName.isEmpty() || newLatStr.isEmpty() || newLonStr.isEmpty()) {
                                        Toast.makeText(this, "請完整填寫所有欄位", Toast.LENGTH_SHORT).show();
                                        return;
                                    }
                                    try {
                                        item.name = newName;
                                        item.lat = Double.parseDouble(newLatStr);
                                        item.lon = Double.parseDouble(newLonStr);
                                        saveToPrefs();
                                        adapter.notifyItemChanged(position);
                                        Toast.makeText(this, "✅ 已更新", Toast.LENGTH_SHORT).show();
                                    } catch (NumberFormatException e) {
                                        Toast.makeText(this, "座標格式錯誤", Toast.LENGTH_SHORT).show();
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    } else {
                        // --- 刪除 ---
                        new AlertDialog.Builder(this)
                                .setTitle("刪除地點")
                                .setMessage("確定要刪除「" + item.name + "」？")
                                .setPositiveButton("刪除", (d2, w2) -> {
                                    savedLocations.remove(position);
                                    saveToPrefs();
                                    adapter.notifyItemRemoved(position);
                                    Toast.makeText(this, "已刪除", Toast.LENGTH_SHORT).show();
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .show();
    }

    private void saveToPrefs() {
        String json = gson.toJson(savedLocations);
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(KEY_SAVED_LIST, json)
                .apply();
    }

    private void loadSavedLocations() {
        String json = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(KEY_SAVED_LIST, "");
        if (!json.isEmpty()) {
            savedLocations.clear();
            List<LocationItem> items = gson.fromJson(json, new TypeToken<List<LocationItem>>(){}.getType());
            savedLocations.addAll(items);
        }
    }

    // 在 MainActivity 類別裡定義這個長字串
    private String getMapHtml() {
        return "<html><head>" +
                "<meta name='viewport' content='width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no' />" +
                "<link rel='stylesheet' href='https://unpkg.com/leaflet/dist/leaflet.css' />" +
                "<script src='https://unpkg.com/leaflet/dist/leaflet.js'></script>" +
                "<style>body, html, #map { height: 100%; width: 100%; margin: 0; padding: 0; }</style>" + // 確保地圖 100% 填滿
                "</head><body><div id='map'></div>" +
                "<script>" +
                "var map = L.map('map').setView([22.6273, 120.3014], 13);" +
                "L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png').addTo(map);" +
                "map.on('click', function(e) {" +
                "   Android.onLocationClick(e.latlng.lat, e.latlng.lng);" +
                "});" +
                "</script></body></html>";
    }

    public class WebAppInterface {
        @android.webkit.JavascriptInterface
        public void onLocationClick(double lat, double lon) {
            // 當網頁地圖被點擊，會自動跑到這裡
            runOnUiThread(() -> {
                etLat.setText(String.format("%.6f", lat));
                etLon.setText(String.format("%.6f", lon));
                Toast.makeText(MainActivity.this, "地圖選位成功！", Toast.LENGTH_SHORT).show();
            });
        }
    }

    private void checkPermissionsOnStart() {
        if (!PermissionUtils.canDrawOverlays(this)) {
            showPermissionDialog(
                    "⚠️ 需要懸浮窗權限",
                    "LonieWalker 需要「顯示在其他應用程式上方」的權限，才能顯示搖桿浮動窗。\n\n請點擊「前往認證」，對本應用程式開啟權限。",
                    () -> PermissionUtils.goToOverlaySettings(this)
            );
            return;
        }
        if (!PermissionUtils.isMockLocationEnabled(this)) {
            showPermissionDialog(
                    "⚠️ 需要模擬位置權限",
                    "LonieWalker 需要在「開發者選項」中被設定為「模擬位置應用程式」才能模擬 GPS。\n\n請點擊「前往認證」，在「選擇模擬位置應用程式」選擇 LonieWalker。",
                    () -> PermissionUtils.goToDeveloperSettings(this)
            );
        }
    }

    private void showPermissionDialog(String title, String message, Runnable onGrant) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("前往認證", (d, w) -> onGrant.run())
                .setNegativeButton("稍後再說", null)
                .show();
    }

    private void checkPermissionsAndStart() {
        if (!PermissionUtils.canDrawOverlays(this)) {
            showPermissionDialog(
                    "⚠️ 需要懸浮窗權限",
                    "LonieWalker 需要「顯示在其他應用程式上方」的權限。\n\n請點擊「前往認證」開啟權限。",
                    () -> PermissionUtils.goToOverlaySettings(this)
            );
            return;
        }
        if (!PermissionUtils.isMockLocationEnabled(this)) {
            showPermissionDialog(
                    "⚠️ 需要模擬位置權限",
                    "LonieWalker 需要在「開發者選項」中被設定為「模擬位置應用程式」。\n\n請點擊「前往認證」後，在「選擇模擬位置應用程式」選擇 LonieWalker。",
                    () -> PermissionUtils.goToDeveloperSettings(this)
            );
            return;
        }
        try {

            double lat = Double.parseDouble(etLat.getText().toString());
            double lon = Double.parseDouble(etLon.getText().toString());
            startWalkerService(lat, lon);
        } catch (Exception e) {
            Toast.makeText(this, "請輸入有效座標", Toast.LENGTH_SHORT).show();
        }
    }

    private void startWalkerService(double lat, double lon) {
        Intent intent = new Intent(this, LonieWalkerService.class);
        intent.putExtra("start_lat", lat);
        intent.putExtra("start_lon", lon);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        btnStart.postDelayed(this::updateStartButtonUI, 200);
    }
}