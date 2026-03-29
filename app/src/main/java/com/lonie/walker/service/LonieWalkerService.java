package com.lonie.walker.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.lonie.walker.R;

public class LonieWalkerService extends Service {
    public static boolean isRunning = false;
    private WindowManager windowManager;
    private LocationManager locationManager;
    private final String provider = LocationManager.GPS_PROVIDER;

    // 視窗 1：左側選單
    private View menuView;
    private WindowManager.LayoutParams menuParams;

    // 視窗 2：右側搖桿
    private View joystickView;
    private WindowManager.LayoutParams joyParams;
    private View joystickStick;

    // 座標與狀態
    private int initialX, initialY;
    private float initialTouchX, initialTouchY;
    private double currentLat = 25.0330, currentLon = 121.5654;
    private float centerX, centerY;
    private final float MAX_RADIUS = 100;
    private float moveDx = 0, moveDy = 0;
    private boolean isMoving = false, isLocked = false;

    private enum SpeedMode {
        WALK(R.drawable.ic_directions_walk, 80000000.0),
        RUN(R.drawable.ic_directions_run, 40000000.0),
        BIKE(R.drawable.ic_directions_bike, 2000000.0);
        final int iconResId; final double divisor;
        SpeedMode(int iconResId, double divisor) { this.iconResId = iconResId; this.divisor = divisor; }
    }
    private SpeedMode currentSpeedMode = SpeedMode.WALK;

    private final Handler moveHandler = new Handler();
    // 1. 修改 moveRunnable，加入隨機擾動
    private final Runnable moveRunnable = new Runnable() {
        @Override
        public void run() {
            if (isMoving) {
                // 加入極小的亂數 (約 0.000005)，模擬走路時的左右晃動
                double jitterLat = (Math.random() - 0.5) * 0.00001;
                double jitterLon = (Math.random() - 0.5) * 0.00001;

                currentLon += (moveDx / currentSpeedMode.divisor) + jitterLon;
                currentLat -= (moveDy / currentSpeedMode.divisor) + jitterLat;

                updateMockLocation(currentLat, currentLon);
                moveHandler.postDelayed(this, 100);
            }
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public void onCreate() {
        isRunning = true;
        startForeground();
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        setupMockLocation();

        LayoutInflater inflater = LayoutInflater.from(this);

        // --- 1. 初始化左側選單 ---
        menuView = inflater.inflate(R.layout.layout_left_menu, null);
        menuParams = createParams(Gravity.TOP | Gravity.START, 0, 200);
        windowManager.addView(menuView, menuParams);
        initMenuLogic(menuView);

        // --- 2. 初始化右側搖桿 ---
        joystickView = inflater.inflate(R.layout.layout_joystick, null);
        // 使用 Gravity.END 讓它預設靠右
        joyParams = createParams(Gravity.TOP | Gravity.END, 0, 200);
        windowManager.addView(joystickView, joyParams);
        initJoystickLogic(joystickView);
    }

    // 通用的 Params 建立方法
    private WindowManager.LayoutParams createParams(int gravity, int x, int y) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY :
                        WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        p.gravity = gravity;
        p.x = x;
        p.y = y;
        return p;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void initMenuLogic(View v) {
        LinearLayout layoutSpeedMenu = v.findViewById(R.id.layout_speed_menu);
        android.widget.ImageButton btnMenu = v.findViewById(R.id.btn_menu);
        android.widget.ImageButton btnLock = v.findViewById(R.id.btn_lock);
        android.widget.ImageView ivStatus = v.findViewById(R.id.tv_current_status);

        btnMenu.setOnClickListener(view -> layoutSpeedMenu.setVisibility(
                layoutSpeedMenu.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        View.OnClickListener speedListener = view -> {
            if (view.getId() == R.id.btn_walk) currentSpeedMode = SpeedMode.WALK;
            else if (view.getId() == R.id.btn_run) currentSpeedMode = SpeedMode.RUN;
            else if (view.getId() == R.id.btn_bike) currentSpeedMode = SpeedMode.BIKE;
            if (ivStatus != null) ivStatus.setImageResource(currentSpeedMode.iconResId);
            layoutSpeedMenu.setVisibility(View.GONE);
        };
        v.findViewById(R.id.btn_walk).setOnClickListener(speedListener);
        v.findViewById(R.id.btn_run).setOnClickListener(speedListener);
        v.findViewById(R.id.btn_bike).setOnClickListener(speedListener);

        btnLock.setOnClickListener(view -> {
            isLocked = !isLocked;
            btnLock.setImageResource(isLocked ? R.drawable.ic_lock : R.drawable.ic_lock_open);
            if (!isLocked) stopMovement();
        });

        android.widget.ImageButton btnRecordLocation = v.findViewById(R.id.btn_record_location);
        if (btnRecordLocation != null) {
            btnRecordLocation.setOnClickListener(view -> {
                Intent broadcast = new Intent("com.lonie.walker.RECORD_LOCATION");
                broadcast.putExtra("lat", currentLat);
                broadcast.putExtra("lon", currentLon);
                LocalBroadcastManager.getInstance(LonieWalkerService.this).sendBroadcast(broadcast);
                android.widget.Toast.makeText(LonieWalkerService.this,
                        String.format("已記錄：%.6f, %.6f", currentLat, currentLon),
                        android.widget.Toast.LENGTH_SHORT).show();
                layoutSpeedMenu.setVisibility(View.GONE);
            });
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void initJoystickLogic(View v) {
        joystickStick = v.findViewById(R.id.joystick_stick);

        // 拖曳搖桿底盤移動「搖桿視窗」
        v.setOnTouchListener((view, event) -> {
            if (isLocked) return false;
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    view.performClick();
                    initialX = joyParams.x; initialY = joyParams.y;
                    initialTouchX = event.getRawX(); initialTouchY = event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    // 注意：因為是 Gravity.END，X 的增加方向是向左，所以用減法
                    joyParams.x = initialX - (int) (event.getRawX() - initialTouchX);
                    joyParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                    windowManager.updateViewLayout(v, joyParams);
                    return true;
            }
            return false;
        });

        // 搖桿球移動邏輯
        joystickStick.setOnTouchListener((view, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    view.performClick();
                    int[] loc = new int[2];
                    view.getLocationOnScreen(loc);
                    centerX = loc[0] + view.getWidth() / 2f - view.getTranslationX();
                    centerY = loc[1] + view.getHeight() / 2f - view.getTranslationY();
                    isMoving = true;
                    moveHandler.post(moveRunnable);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - centerX;
                    float dy = event.getRawY() - centerY;
                    double dist = Math.sqrt(dx * dx + dy * dy);
                    if (dist > MAX_RADIUS) {
                        dx = (float) (dx * MAX_RADIUS / dist);
                        dy = (float) (dy * MAX_RADIUS / dist);
                    }
                    view.setTranslationX(dx); view.setTranslationY(dy);
                    moveDx = dx; moveDy = dy;
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!isLocked) stopMovement();
                    return true;
            }
            return false;
        });
    }

    private void stopMovement() {
        isMoving = false;
        moveHandler.removeCallbacks(moveRunnable);
        moveDx = 0; moveDy = 0;
        if (joystickStick != null) {
            joystickStick.setTranslationX(0);
            joystickStick.setTranslationY(0);
        }
    }

    // --- Mock Location 相關 (保持不變) ---
    private void setupMockLocation() {
        try {
            locationManager.addTestProvider(provider, false, false, false, false, true, true, true,
                    android.location.provider.ProviderProperties.POWER_USAGE_LOW,
                    android.location.provider.ProviderProperties.ACCURACY_FINE);
            locationManager.setTestProviderEnabled(provider, true);
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void updateMockLocation(double lat, double lon) {
        Location mockLocation = new Location(provider);
        mockLocation.setLatitude(lat);
        mockLocation.setLongitude(lon);
        mockLocation.setAltitude(20.0 + Math.random() * 2.0); // 高度也給一點點變化
        mockLocation.setTime(System.currentTimeMillis());

        // 💡 重要：皮克敏會檢查速度。模擬 1.2m/s ~ 1.5m/s 的走路速度
        float simulatedSpeed = isMoving ? 1.35f : 0.0f;
        mockLocation.setSpeed(simulatedSpeed);

        // 💡 準確度設在 3~8 公尺之間，太準反而不像手機 GPS
        mockLocation.setAccuracy((float) (3.0 + Math.random() * 5.0));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            mockLocation.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        }

        // 針對 Android 10+ 的額外屬性設定 (選填)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // 部分新機型需要這個標記
            Bundle bundle = new Bundle();
            bundle.putBoolean("mockLocation", true);
            mockLocation.setExtras(bundle);
        }

        try {
            locationManager.setTestProviderLocation(provider, mockLocation);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void startForeground() {
        String ID = "lonie_walker_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel c = new NotificationChannel(ID, "LonieWalker", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
        startForeground(1, new Notification.Builder(this, ID)
                .setContentTitle("LonieWalker 運行中").setSmallIcon(android.R.drawable.ic_menu_mylocation).build());
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        // 1. 停止移動邏輯，防止 Handler 繼續運行
        stopMovement();

        // 2. 徹底移除懸浮窗（雙視窗模式）
        try {
            if (windowManager != null) {
                if (menuView != null && menuView.isAttachedToWindow()) {
                    windowManager.removeView(menuView);
                }
                if (joystickView != null && joystickView.isAttachedToWindow()) {
                    windowManager.removeView(joystickView);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        // 3. 關閉測試提供者 (模擬 GPS 關閉)
        if (locationManager != null) {
            try {
                locationManager.removeTestProvider(provider);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        super.onDestroy();
    }
}