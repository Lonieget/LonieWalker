package com.lonie.walker.service;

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
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.lonie.walker.R;

public class LonieWalkerService extends Service {
    // 視窗拖曳座標記錄
    private int initialX, initialY;
    private float initialTouchX, initialTouchY;

    private WindowManager windowManager;
    private View floatingView;
    private View joystickStick;
    private LocationManager locationManager;
    private String provider = LocationManager.GPS_PROVIDER;

    private double currentLat = 25.0330;
    private double currentLon = 121.5654;

    private float centerX, centerY;
    private final float MAX_RADIUS = 100;

    private boolean isLocked = false;
    private LinearLayout layoutSpeedMenu;
    private Button btnMenu, btnLock, btnWalk, btnRun, btnBike;
    private TextView tvStatus;

    private final Handler moveHandler = new Handler();
    private float moveDx = 0;
    private float moveDy = 0;
    private boolean isMoving = false;

    private enum SpeedMode {
        WALK("🚶 走路", 50000000.0),
        RUN("🏃 跑步", 10000000.0),
        BIKE("🚲 騎車", 2000000.0);

        String label;
        double divisor;
        SpeedMode(String label, double divisor) {
            this.label = label;
            this.divisor = divisor;
        }
    }

    private SpeedMode currentSpeedMode = SpeedMode.WALK;

    private final Runnable moveRunnable = new Runnable() {
        @Override
        public void run() {
            if (isMoving) {
                currentLon += (moveDx / currentSpeedMode.divisor);
                currentLat -= (moveDy / currentSpeedMode.divisor);
                updateMockLocation(currentLat, currentLon);
                moveHandler.postDelayed(this, 100);
            }
        }
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        startForeground();
        super.onCreate();

        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        setupMockLocation();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

        floatingView = LayoutInflater.from(this).inflate(R.layout.joystick_layout, null);

        joystickStick = floatingView.findViewById(R.id.joystick_stick);
        layoutSpeedMenu = floatingView.findViewById(R.id.layout_speed_menu);
        btnMenu = floatingView.findViewById(R.id.btn_menu);
        btnLock = floatingView.findViewById(R.id.btn_lock);
        btnWalk = floatingView.findViewById(R.id.btn_walk);
        btnRun = floatingView.findViewById(R.id.btn_run);
        btnBike = floatingView.findViewById(R.id.btn_bike);
        tvStatus = floatingView.findViewById(R.id.tv_current_status);

        // 4. 左側直列選單邏輯
        btnMenu.setOnClickListener(v -> {
            layoutSpeedMenu.setVisibility(layoutSpeedMenu.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });

        View.OnClickListener speedListener = v -> {
            if (v.getId() == R.id.btn_walk) currentSpeedMode = SpeedMode.WALK;
            else if (v.getId() == R.id.btn_run) currentSpeedMode = SpeedMode.RUN;
            else if (v.getId() == R.id.btn_bike) currentSpeedMode = SpeedMode.BIKE;

            if (tvStatus != null) tvStatus.setText(currentSpeedMode.label);
            layoutSpeedMenu.setVisibility(View.GONE);
        };
        btnWalk.setOnClickListener(speedListener);
        btnRun.setOnClickListener(speedListener);
        btnBike.setOnClickListener(speedListener);

        // 5. 鎖定邏輯
        btnLock.setOnClickListener(v -> {
            isLocked = !isLocked;
            btnLock.setText(isLocked ? "🔒" : "🔓");
            if (!isLocked) {
                isMoving = false;
                moveHandler.removeCallbacks(moveRunnable);
                moveDx = 0; moveDy = 0;
                joystickStick.setTranslationX(0);
                joystickStick.setTranslationY(0);
            }
        });

        // 視窗參數
        final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ?
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY :
                        WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);

        params.gravity = Gravity.TOP | Gravity.START;
        params.y = 200;
        windowManager.addView(floatingView, params);

        // --- 拖曳邏輯：整合側邊欄與搖桿底盤 ---
        View.OnTouchListener dragListener = (v, event) -> {
            // 如果鎖定中，禁止移動視窗位置，避免誤觸
            if (isLocked) return false;

            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    initialX = params.x;
                    initialY = params.y;
                    initialTouchX = event.getRawX();
                    initialTouchY = event.getRawY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    params.x = initialX + (int) (event.getRawX() - initialTouchX);
                    params.y = initialY + (int) (event.getRawY() - initialTouchY);
                    windowManager.updateViewLayout(floatingView, params);
                    return true;
            }
            return false;
        };

        // 綁定左側選單與右側容器，讓兩邊都可以拖曳位置
        View leftMenu = floatingView.findViewById(R.id.layout_left_menu);
        View joystickContainer = floatingView.findViewById(R.id.layout_joystick_container);
        if (leftMenu != null) leftMenu.setOnTouchListener(dragListener);
        if (joystickContainer != null) joystickContainer.setOnTouchListener(dragListener);


        // 6. 右側搖桿內圈邏輯 (模擬移動)
        joystickStick.setOnTouchListener((v, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    // 重要：按下時要獲取當前的絕對中心點，解決拖曳視窗後座標偏移問題
                    int[] loc = new int[2];
                    v.getLocationOnScreen(loc);
                    centerX = loc[0] + v.getWidth() / 2f - v.getTranslationX();
                    centerY = loc[1] + v.getHeight() / 2f - v.getTranslationY();

                    isMoving = true;
                    moveHandler.post(moveRunnable);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - centerX;
                    float dy = event.getRawY() - centerY;
                    double distance = Math.sqrt(dx * dx + dy * dy);

                    if (distance > MAX_RADIUS) {
                        dx = (float) (dx * MAX_RADIUS / distance);
                        dy = (float) (dy * MAX_RADIUS / distance);
                    }

                    v.setTranslationX(dx);
                    v.setTranslationY(dy);
                    moveDx = dx;
                    moveDy = dy;
                    return true;

                case MotionEvent.ACTION_UP:
                    if (!isLocked) {
                        isMoving = false;
                        moveHandler.removeCallbacks(moveRunnable);
                        moveDx = 0; moveDy = 0;
                        v.setTranslationX(0); v.setTranslationY(0);
                    }
                    return true;
            }
            return false;
        });
    }

    // ... 其餘 (setupMockLocation, updateMockLocation, startForeground 等) 保持不變 ...
    private void setupMockLocation() {
        try {
            locationManager.addTestProvider(provider, false, false, false, false, true, true, true,
                    android.location.provider.ProviderProperties.POWER_USAGE_LOW,
                    android.location.provider.ProviderProperties.ACCURACY_FINE);
            locationManager.setTestProviderEnabled(provider, true);
        } catch (SecurityException e) { e.printStackTrace(); }
    }

    private void updateMockLocation(double lat, double lon) {
        Location mockLocation = new Location(provider);
        mockLocation.setLatitude(lat);
        mockLocation.setLongitude(lon);
        mockLocation.setAltitude(3.0);
        mockLocation.setTime(System.currentTimeMillis());
        mockLocation.setSpeed(1.5f);
        mockLocation.setAccuracy(5.0f);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            mockLocation.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        }
        try { locationManager.setTestProviderLocation(provider, mockLocation); } catch (Exception e) { e.printStackTrace(); }
    }

    private void startForeground() {
        String CHANNEL_ID = "lonie_walker_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "LonieWalker Service", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
        Notification notification = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("LonieWalker 運行中")
                .setContentText("正在模擬 GPS 位置...")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .build();
        startForeground(1, notification);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isMoving = false;
        moveHandler.removeCallbacks(moveRunnable);
        if (floatingView != null) windowManager.removeView(floatingView);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("start_lat")) {
            currentLat = intent.getDoubleExtra("start_lat", 25.0330);
            currentLon = intent.getDoubleExtra("start_lon", 121.5654);
            updateMockLocation(currentLat, currentLon);
        }
        return START_STICKY;
    }
}