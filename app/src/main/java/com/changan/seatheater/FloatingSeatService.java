package com.changan.seatheater;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

public class FloatingSeatService extends Service {
    private WindowManager windowManager;
    private View floatingView;
    private ChanganCanHelper canHelper;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotification();
        canHelper = new ChanganCanHelper();
        canHelper.connect(this, (connected, ambientTemp) -> {
            if (connected) {
                checkAutoStart(ambientTemp);
            }
        });
        setupFloatingButton();
    }

    private void checkAutoStart(float ambientTemp) {
        SharedPreferences prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);
        boolean autoStart = prefs.getBoolean("auto_start", false);
        int threshold = prefs.getInt("temp_threshold", 5);
        int timerMinutes = prefs.getInt("timer_minutes", 15);

        if (autoStart && !Float.isNaN(ambientTemp) && ambientTemp <= threshold) {
            canHelper.setSeatHeat(ChanganCanHelper.ZONE_DRIVER, 3);
            if (timerMinutes > 0) {
                handler.removeCallbacksAndMessages(null);
                handler.postDelayed(() -> {
                    canHelper.setSeatHeat(ChanganCanHelper.ZONE_DRIVER, 0);
                    canHelper.setSeatHeat(ChanganCanHelper.ZONE_PASSENGER, 0);
                }, timerMinutes * 60 * 1000L);
            }
        }
    }

    private void setupFloatingButton() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (windowManager == null) return;

        floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_button, null);

        int layoutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutFlag,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);

        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 40;
        params.y = 200;

        floatingView.setOnTouchListener(new View.OnTouchListener() {
            private int initialX, initialY;
            private float initialTouchX, initialTouchY;
            private long touchStartTime;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = params.x;
                        initialY = params.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        touchStartTime = System.currentTimeMillis();
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (System.currentTimeMillis() - touchStartTime < 200) {
                            v.performClick();
                            Intent intent = new Intent(FloatingSeatService.this, MainActivity.class);
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                            startActivity(intent);
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initialX + (int) (event.getRawX() - initialTouchX);
                        params.y = initialY + (int) (event.getRawY() - initialTouchY);
                        windowManager.updateViewLayout(floatingView, params);
                        return true;
                }
                return false;
            }
        });

        try {
            windowManager.addView(floatingView, params);
        } catch (Exception ignored) {
        }
    }

    private void startForegroundNotification() {
        String channelId = "seat_heater_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId,
                    "Seat Heater Service",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
        Notification notification = new Notification.Builder(this, channelId)
                .setContentTitle("Seat Heater активен")
                .setContentText("Быстрый доступ к подогреву сидений")
                .setSmallIcon(R.drawable.ic_seat)
                .build();
        startForeground(101, notification);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (canHelper != null) {
            canHelper.disconnect();
        }
        if (floatingView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
