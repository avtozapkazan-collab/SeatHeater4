package com.changan.seatheater;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private static final int REQ_STORAGE_PERM = 201;
    private static final int REQ_CREATE_LOG_DOC = 202;
    private static final String LOG_FILE_NAME = "seatheater_can_log.txt";

    private ChanganCanHelper canHelper;
    private TextView tvStatus, tvDriverLevel, tvPassengerLevel, tvTempThreshold, tvTimer, tvDiagLog, tvUsbPath;
    private SeekBar sbDriver, sbPassenger, sbTempThreshold, sbTimer;
    private Switch swAutoStart;
    private SharedPreferences prefs;
    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private Runnable turnOffRunnable;
    private final int[] timerOptions = {0, 5, 10, 15, 20, 30, 45};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("seat_prefs", MODE_PRIVATE);

        tvStatus = findViewById(R.id.tvStatus);
        tvDriverLevel = findViewById(R.id.tvDriverLevel);
        tvPassengerLevel = findViewById(R.id.tvPassengerLevel);
        tvTempThreshold = findViewById(R.id.tvTempThreshold);
        tvTimer = findViewById(R.id.tvTimer);
        tvDiagLog = findViewById(R.id.tvDiagLog);
        tvUsbPath = findViewById(R.id.tvUsbPath);

        sbDriver = findViewById(R.id.sbDriver);
        sbPassenger = findViewById(R.id.sbPassenger);
        sbTempThreshold = findViewById(R.id.sbTempThreshold);
        sbTimer = findViewById(R.id.sbTimer);
        swAutoStart = findViewById(R.id.swAutoStart);

        Button btnTurnOffAll = findViewById(R.id.btnTurnOffAll);
        Button btnFloating = findViewById(R.id.btnFloating);
        Button btnRetryCan = findViewById(R.id.btnRetryCan);
        Button btnCopyDiag = findViewById(R.id.btnCopyDiag);
        Button btnSaveUsb = findViewById(R.id.btnSaveUsb);

        connectCan();

        btnSaveUsb.setOnClickListener(v -> handleSaveLogToUsb());

        btnRetryCan.setOnClickListener(v -> {
            if (canHelper != null) {
                canHelper.disconnect();
            }
            tvStatus.setText("CAN: переподключение... | Улица: --°C");
            connectCan();
        });

        btnCopyDiag.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SeatHeater CAN Log", tvDiagLog.getText()));
                Toast.makeText(this, "Лог диагностики скопирован", Toast.LENGTH_SHORT).show();
            }
        });

        sbDriver.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateLevelLabel(tvDriverLevel, progress);
                if (fromUser) {
                    canHelper.setSeatHeat(ChanganCanHelper.ZONE_DRIVER, progress);
                    scheduleAutoOff();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        sbPassenger.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateLevelLabel(tvPassengerLevel, progress);
                if (fromUser) {
                    canHelper.setSeatHeat(ChanganCanHelper.ZONE_PASSENGER, progress);
                    scheduleAutoOff();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        btnTurnOffAll.setOnClickListener(v -> {
            sbDriver.setProgress(0);
            sbPassenger.setProgress(0);
            canHelper.setSeatHeat(ChanganCanHelper.ZONE_DRIVER, 0);
            canHelper.setSeatHeat(ChanganCanHelper.ZONE_PASSENGER, 0);
            if (turnOffRunnable != null) timerHandler.removeCallbacks(turnOffRunnable);
            Toast.makeText(this, "Подогрев выключен", Toast.LENGTH_SHORT).show();
        });

        boolean savedAuto = prefs.getBoolean("auto_start", false);
        int savedTemp = Math.max(-30, Math.min(20, prefs.getInt("temp_threshold", 5)));
        int savedTimerIdx = Math.max(0, Math.min(timerOptions.length - 1, prefs.getInt("timer_idx", 3)));

        swAutoStart.setChecked(savedAuto);
        sbTempThreshold.setProgress(savedTemp + 30);
        sbTimer.setProgress(savedTimerIdx);
        tvTempThreshold.setText("Включать, если на улице ниже: " + (savedTemp > 0 ? "+" + savedTemp : savedTemp) + " °C");
        tvTimer.setText(timerOptions[savedTimerIdx] == 0
                ? "Таймер автоотключения: Выкл"
                : "Таймер автоотключения: " + timerOptions[savedTimerIdx] + " мин");

        swAutoStart.setOnCheckedChangeListener((buttonView, isChecked) ->
                prefs.edit().putBoolean("auto_start", isChecked).apply());

        sbTempThreshold.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int temp = progress - 30;
                tvTempThreshold.setText("Включать, если на улице ниже: " + (temp > 0 ? "+" + temp : temp) + " °C");
                prefs.edit().putInt("temp_threshold", temp).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        sbTimer.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int idx = Math.max(0, Math.min(timerOptions.length - 1, progress));
                int mins = timerOptions[idx];
                tvTimer.setText(mins == 0 ? "Таймер автоотключения: Выкл" : "Таймер автоотключения: " + mins + " мин");
                prefs.edit().putInt("timer_idx", idx).putInt("timer_minutes", mins).apply();
                scheduleAutoOff();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        btnFloating.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                Toast.makeText(this, "Разрешите показ поверх других окон и нажмите ещё раз", Toast.LENGTH_LONG).show();
            } else {
                Intent serviceIntent = new Intent(this, FloatingSeatService.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent);
                } else {
                    startService(serviceIntent);
                }
                Toast.makeText(this, "Плавающая кнопка запущена", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void handleSaveLogToUsb() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    Manifest.permission.READ_EXTERNAL_STORAGE
            }, REQ_STORAGE_PERM);
            return;
        }
        writeLogNow();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE_PERM) {
            writeLogNow();
        }
    }

    private void writeLogNow() {
        String content = (canHelper != null && canHelper.getDiagnosticsText().length() > 0)
                ? canHelper.getDiagnosticsText()
                : tvDiagLog.getText().toString();

        List<String> savedPaths = new ArrayList<>();
        boolean usbSaved = false;

        for (File candidateDir : findUsbMountDirs()) {
            File outFile = new File(candidateDir, LOG_FILE_NAME);
            if (writeTextToFile(outFile, content)) {
                savedPaths.add("USB: " + outFile.getAbsolutePath());
                usbSaved = true;
            }
        }

        File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (downloadsDir != null) {
            if (!downloadsDir.exists()) downloadsDir.mkdirs();
            File dlFile = new File(downloadsDir, LOG_FILE_NAME);
            if (writeTextToFile(dlFile, content)) {
                savedPaths.add("Память: " + dlFile.getAbsolutePath());
            }
        }

        File appExtDir = getExternalFilesDir(null);
        if (appExtDir != null) {
            File appFile = new File(appExtDir, LOG_FILE_NAME);
            if (writeTextToFile(appFile, content)) {
                savedPaths.add("App: " + appFile.getAbsolutePath());
            }
        }

        if (!savedPaths.isEmpty()) {
            StringBuilder msg = new StringBuilder();
            for (String p : savedPaths) {
                if (msg.length() > 0) msg.append("\n");
                msg.append("Сохранено -> ").append(p);
            }
            tvUsbPath.setText(msg.toString());
            Toast.makeText(this, usbSaved ? "Лог записан на флешку!" : "Сохранено в Download (выберите флешку)", Toast.LENGTH_LONG).show();
        }

        if (!usbSaved) {
            openUsbPicker();
        }
    }

    private List<File> findUsbMountDirs() {
        List<File> dirs = new ArrayList<>();
        String[] scanRoots = {"/storage", "/mnt", "/mnt/media_rw"};
        for (String root : scanRoots) {
            File rootDir = new File(root);
            if (!rootDir.exists() || !rootDir.isDirectory()) continue;
            File[] list = rootDir.listFiles();
            if (list == null) continue;
            for (File f : list) {
                if (!f.isDirectory()) continue;
                String name = f.getName().toLowerCase(Locale.US);
                if (name.equals("emulated") || name.equals("self") || name.equals("asec")
                        || name.equals("obb") || name.equals("secure") || name.equals("runtime")) {
                    continue;
                }
                dirs.add(f);
            }
        }
        return dirs;
    }

    private boolean writeTextToFile(File file, String content) {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void openUsbPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, LOG_FILE_NAME);
            startActivityForResult(intent, REQ_CREATE_LOG_DOC);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CREATE_LOG_DOC && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String content = (canHelper != null && canHelper.getDiagnosticsText().length() > 0)
                    ? canHelper.getDiagnosticsText()
                    : tvDiagLog.getText().toString();
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    os.write(content.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    tvUsbPath.setText("Сохранено на выбранный носитель: " + uri.toString());
                    Toast.makeText(this, "Лог сохранён на выбранную флешку!", Toast.LENGTH_LONG).show();
                }
            } catch (Throwable e) {
                Toast.makeText(this, "Ошибка записи: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void connectCan() {
        canHelper = new ChanganCanHelper();
        canHelper.setDiagnosticsListener(text -> runOnUiThread(() -> tvDiagLog.setText(text)));
        canHelper.connect(this, (connected, ambientTemp) -> runOnUiThread(() -> {
            String tempStr = Float.isNaN(ambientTemp)
                    ? "--°C"
                    : String.format(Locale.getDefault(), "%.1f°C", ambientTemp);
            tvStatus.setText((connected ? "CAN: OK" : "CAN: тест") + " | Улица: " + tempStr);
            tvDiagLog.setText(canHelper.getDiagnosticsText());
            if (connected) {
                int dLvl = Math.max(0, Math.min(3, canHelper.getSeatHeat(ChanganCanHelper.ZONE_DRIVER)));
                int pLvl = Math.max(0, Math.min(3, canHelper.getSeatHeat(ChanganCanHelper.ZONE_PASSENGER)));
                sbDriver.setProgress(dLvl);
                sbPassenger.setProgress(pLvl);
                updateLevelLabel(tvDriverLevel, dLvl);
                updateLevelLabel(tvPassengerLevel, pLvl);
            }
        }));
    }

    private void updateLevelLabel(TextView tv, int level) {
        switch (level) {
            case 0: tv.setText("Выключено (0)"); break;
            case 1: tv.setText("Уровень 1 (Слабый)"); break;
            case 2: tv.setText("Уровень 2 (Средний)"); break;
            case 3: tv.setText("Уровень 3 (Максимум)"); break;
        }
    }

    private void scheduleAutoOff() {
        if (turnOffRunnable != null) timerHandler.removeCallbacks(turnOffRunnable);
        int idx = Math.max(0, Math.min(timerOptions.length - 1, sbTimer.getProgress()));
        int mins = timerOptions[idx];
        if (mins > 0 && (sbDriver.getProgress() > 0 || sbPassenger.getProgress() > 0)) {
            turnOffRunnable = () -> {
                sbDriver.setProgress(0);
                sbPassenger.setProgress(0);
                canHelper.setSeatHeat(ChanganCanHelper.ZONE_DRIVER, 0);
                canHelper.setSeatHeat(ChanganCanHelper.ZONE_PASSENGER, 0);
            };
            timerHandler.postDelayed(turnOffRunnable, mins * 60 * 1000L);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (turnOffRunnable != null) {
            timerHandler.removeCallbacks(turnOffRunnable);
        }
        if (canHelper != null) {
            canHelper.disconnect();
        }
    }
}
