package com.technotrendz.technortk;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.technotrendz.technortk.network.ApiClient;
import com.technotrendz.technortk.network.AuthService;
import com.technotrendz.technortk.network.LoginRequest;
import com.technotrendz.technortk.network.LoginResponse;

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

        // 🔥 HANDLE USB HERE

        loginBtn.setOnClickListener(v -> login());

        checkLocationPermission();
    }

    // 🔥 VERY IMPORTANT (when app already open)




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

                    SharedPreferences prefs =
                            getSharedPreferences("auth", MODE_PRIVATE);

                    prefs.edit()
                            .putString("token", SESSION_TOKEN)
                            .putString("username", SESSION_USERNAME)
                            .putString("role", SESSION_ROLE)
                            .apply();

                    // ✅ START HEARTBEAT
                    HeartbeatManager.start(
                            LoginViewsActivity.this,
                            SESSION_TOKEN
                    );

                    // 🔥 GO TO ASSIGNMENTS
                    boolean fromUsb = getIntent().getBooleanExtra("from_usb", false);

                    if (fromUsb) {
                        startActivity(new Intent(
                                LoginViewsActivity.this,
                                SurveyActivity.class
                        ));
                    } else {
                        startActivity(new Intent(
                                LoginViewsActivity.this,
                                AssignmentListActivity.class
                        ));
                    }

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

    private void checkLocationPermission() {

        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION},
                    LOCATION_PERMISSION_CODE
            );
        }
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

                Log.d("PERMISSION", "Location granted");

            } else {
                Log.e("PERMISSION", "Location denied");
            }
        }
    }
}