package com.example.gnssbluetoothviewer;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.gnssbluetoothviewer.network.ApiClient;
import com.example.gnssbluetoothviewer.network.AuthService;
import com.example.gnssbluetoothviewer.network.LoginRequest;
import com.example.gnssbluetoothviewer.network.LoginResponse;
import com.example.gnssbluetoothviewer.HeartbeatManager; // ✅ NEW

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class LoginViewsActivity extends AppCompatActivity {

    EditText usernameInput, passwordInput;
    Button loginBtn;

    public static String SESSION_TOKEN = null;
    public static String SESSION_USERNAME = null;
    public static String SESSION_ROLE = null;
    private static final int LOCATION_PERMISSION_CODE = 1001;
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        usernameInput = findViewById(R.id.usernameInput);
        passwordInput = findViewById(R.id.passwordInput);
        loginBtn = findViewById(R.id.loginBtn);

        loginBtn.setOnClickListener(v -> login());
        checkLocationPermission();
    }
    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {

        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == LOCATION_PERMISSION_CODE) {

            if (grantResults.length > 0 &&
                    grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {

                android.util.Log.d("PERMISSION", "Location granted");

            } else {
                android.util.Log.e("PERMISSION", "Location denied");
            }
        }
    }
    private void checkLocationPermission() {

        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION},
                    LOCATION_PERMISSION_CODE
            );
        }
    }
    private void login() {

        String username = usernameInput.getText().toString().trim();
        String password = passwordInput.getText().toString();
        usernameInput.setText(username);
        AuthService authService =
                ApiClient.getClient().create(AuthService.class);

        LoginRequest request = new LoginRequest(username, password);

        authService.login(request).enqueue(new Callback<LoginResponse>() {
            @Override
            public void onResponse(Call<LoginResponse> call,
                                   Response<LoginResponse> response) {

                if (response.isSuccessful() && response.body() != null) {

                    LoginResponse res = response.body();

                    SESSION_TOKEN = res.token;
                    SESSION_USERNAME = res.username;
                    SESSION_ROLE = res.role;

                    /* SAVE SESSION TO STORAGE */
                    SharedPreferences prefs =
                            getSharedPreferences("auth", MODE_PRIVATE);

                    prefs.edit()
                            .putString("token", SESSION_TOKEN)
                            .putString("username", SESSION_USERNAME)
                            .putString("role", SESSION_ROLE)
                            .apply();

                    // ✅ START HEARTBEAT AFTER LOGIN
                    HeartbeatManager.start(
                            LoginViewsActivity.this,
                            SESSION_TOKEN
                    );
                    startActivity(new Intent(
                            LoginViewsActivity.this,
                            AssignmentListActivity.class
                    ));

                    finish();

                } else {
                    Toast.makeText(
                            LoginViewsActivity.this,
                            "Login failed",
                            Toast.LENGTH_SHORT
                    ).show();
                }
            }

            @Override
            public void onFailure(Call<LoginResponse> call, Throwable t) {
                Toast.makeText(
                        LoginViewsActivity.this,
                        "Network error",
                        Toast.LENGTH_SHORT
                ).show();
            }
        });

    }
}