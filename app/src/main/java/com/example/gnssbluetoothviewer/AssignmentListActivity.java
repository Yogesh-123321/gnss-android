package com.example.gnssbluetoothviewer;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.content.res.ColorStateList;

import androidx.appcompat.app.AppCompatActivity;

import com.example.gnssbluetoothviewer.models.Assignment;
import com.example.gnssbluetoothviewer.models.MyAssignmentsResponse;

import com.example.gnssbluetoothviewer.HeartbeatManager;
import com.example.gnssbluetoothviewer.network.AuthService;
import com.example.gnssbluetoothviewer.network.ApiClient;
import androidx.appcompat.app.AlertDialog;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import com.example.gnssbluetoothviewer.LoginViewsActivity;
import android.os.Handler;
public class AssignmentListActivity extends AppCompatActivity {

    TextView assignedCount, pendingCount, completedCount;
    LinearLayout pendingContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_assignment_list);

        assignedCount = findViewById(R.id.assignedCount);
        pendingCount = findViewById(R.id.pendingCount);
        completedCount = findViewById(R.id.completedCount);
        pendingContainer = findViewById(R.id.pendingContainer);
        Button logoutBtn = findViewById(R.id.logoutBtn);
        logoutBtn.setOnClickListener(v -> showLogoutConfirmation());
        loadAssignments();
    }

    private void loadAssignments() {

        SharedPreferences prefs = getSharedPreferences("auth", MODE_PRIVATE);
        String token = prefs.getString("token", null);

        if (token == null) {
            Toast.makeText(this, "Session expired. Please login again.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        AuthService service =
                ApiClient.getClient().create(AuthService.class);

        service.getMyAssignments("Bearer " + token)
                .enqueue(new Callback<MyAssignmentsResponse>() {

                    @Override
                    public void onResponse(
                            Call<MyAssignmentsResponse> call,
                            Response<MyAssignmentsResponse> response
                    ) {

                        if (!response.isSuccessful() || response.body() == null) {
                            Toast.makeText(AssignmentListActivity.this,
                                    "Failed to load assignments",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }

                        MyAssignmentsResponse data = response.body();

                        assignedCount.setText(String.valueOf(data.stats.assigned));
                        pendingCount.setText(String.valueOf(data.stats.pending));
                        completedCount.setText(String.valueOf(data.stats.completed));

                        pendingContainer.removeAllViews();

                        for (Assignment a : data.assignments) {

                            if (!"pending".equalsIgnoreCase(a.status)) continue;

                            // ================= CARD =================
                            LinearLayout card = new LinearLayout(AssignmentListActivity.this);
                            card.setOrientation(LinearLayout.VERTICAL);
                            card.setPadding(40, 40, 40, 40);
                            card.setBackgroundResource(R.drawable.glass_card);

                            LinearLayout.LayoutParams params =
                                    new LinearLayout.LayoutParams(
                                            LinearLayout.LayoutParams.MATCH_PARENT,
                                            LinearLayout.LayoutParams.WRAP_CONTENT
                                    );
                            params.setMargins(0, 0, 0, 32);
                            card.setLayoutParams(params);

                            // ================= TITLE =================
                            TextView title = new TextView(AssignmentListActivity.this);
                            title.setText("Survey: " + a.surveyName);
                            title.setTextSize(18);
                            title.setTypeface(null, Typeface.BOLD);
                            title.setTextColor(0xFF000000); // BLACK
                            title.setPadding(0, 0, 0, 12);

                            // ================= ID =================
                            TextView id = new TextView(AssignmentListActivity.this);
                            id.setText("Assignment ID: " + a._id);
                            id.setTextSize(14);
                            id.setTextColor(0xFF444444); // DARK GREY
                            id.setPadding(0, 0, 0, 20);

                            // ================= START BUTTON =================
                            Button startBtn = new Button(AssignmentListActivity.this);
                            startBtn.setText("Start Survey");
                            startBtn.setTextColor(0xFFFFFFFF); // WHITE
                            startBtn.setAllCaps(false);

                            startBtn.setBackgroundTintList(
                                    ColorStateList.valueOf(0xFF15803D) // PROFESSIONAL GREEN
                            );

                            LinearLayout.LayoutParams btnParams =
                                    new LinearLayout.LayoutParams(
                                            LinearLayout.LayoutParams.MATCH_PARENT,
                                            LinearLayout.LayoutParams.WRAP_CONTENT
                                    );
                            startBtn.setLayoutParams(btnParams);

                            startBtn.setOnClickListener(v -> {

                                Intent intent = new Intent(
                                        AssignmentListActivity.this,
                                        SurveyActivity.class
                                );

                                intent.putExtra("surveyName", a.surveyName);
                                intent.putExtra("assignmentId", a._id);

                                startActivity(intent);
                            });

                            // ================= ADD VIEWS =================
                            card.addView(title);
                            card.addView(id);
                            card.addView(startBtn);

                            pendingContainer.addView(card);
                        }
                    }

                    @Override
                    public void onFailure(
                            Call<MyAssignmentsResponse> call,
                            Throwable t
                    ) {
                        Toast.makeText(AssignmentListActivity.this,
                                "Network error",
                                Toast.LENGTH_SHORT).show();
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadAssignments();
    }
    private void logoutUser() {

        HeartbeatManager.stop();

        Intent stopIntent = new Intent(this, GnssMockService.class);
        stopIntent.setAction(GnssMockService.ACTION_STOP_GNSS);
        startService(stopIntent);

        // wait briefly so disconnect API finishes
        new Handler().postDelayed(() -> {

            SharedPreferences prefs =
                    getSharedPreferences("auth", MODE_PRIVATE);

            String token = prefs.getString("token", null);

            if (token != null) {

                AuthService service =
                        ApiClient.getClient().create(AuthService.class);

                service.logout("Bearer " + token).enqueue(new Callback<Void>() {
                    public void onResponse(Call<Void> call, Response<Void> response) {}
                    public void onFailure(Call<Void> call, Throwable t) {}
                });
            }

            prefs.edit().clear().apply();

            LoginViewsActivity.SESSION_TOKEN = null;
            LoginViewsActivity.SESSION_USERNAME = null;
            LoginViewsActivity.SESSION_ROLE = null;

            Intent intent = new Intent(this, LoginViewsActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);

        }, 800); // allow disconnect API to finish
    }
    private void showLogoutConfirmation() {

        new AlertDialog.Builder(this)
                .setTitle("Logout")
                .setMessage("Are you sure you want to logout?")
                .setCancelable(true)

                .setPositiveButton("Logout", (dialog, which) -> {
                    logoutUser();
                })

                .setNegativeButton("Cancel", (dialog, which) -> {
                    dialog.dismiss();
                })

                .show();
    }
}
