package com.example.gnssbluetoothviewer.network;
import java.util.Map;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.POST;
import retrofit2.http.Header;
import retrofit2.http.GET;
import retrofit2.http.PATCH;
import retrofit2.http.Path;
import com.example.gnssbluetoothviewer.models.MyAssignmentsResponse;
import com.example.gnssbluetoothviewer.models.AssignmentTrackResponse;
import com.example.gnssbluetoothviewer.models.TrackPoint;
import java.util.List;
import java.util.Map;
import com.example.gnssbluetoothviewer.models.RecordedTrackRequest;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import okhttp3.MediaType;
import retrofit2.http.Multipart;
import retrofit2.http.Part;
public interface AuthService {

    @POST("auth/login")
    Call<LoginResponse> login(@Body LoginRequest request);

    @GET("assignments/my")
    Call<MyAssignmentsResponse> getMyAssignments(
            @Header("Authorization") String token
    );

    @PATCH("assignments/{id}/complete")
    Call<Void> completeAssignment(
            @Header("Authorization") String token,
            @Path("id") String assignmentId
    );

    @GET("assignments/{id}/track")
    Call<AssignmentTrackResponse> getAssignmentTrack(
            @Header("Authorization") String token,
            @Path("id") String assignmentId
    );

    @PATCH("assignments/{id}/recorded-track")
    Call<Void> uploadRecordedTrack(
            @Header("Authorization") String token,
            @Path("id") String id,
            @Body RecordedTrackRequest body
    );

    @Multipart
    @POST("assignments/{id}/submit-kmz")   // ✅ FIXED (removed /api and leading slash)
    Call<Void> submitKmz(
            @Header("Authorization") String token,
            @Path("id") String id,
            @Part MultipartBody.Part file
    );

    @PATCH("auth/location")   // ✅ CORRECT
    Call<Void> updateLocation(
            @Header("Authorization") String token,
            @Body Map<String, Double> body
    );

    @POST("auth/logout")
    Call<Void> logout(
            @Header("Authorization") String token
    );
    @POST("auth/break")
    Call<Void> updateBreak(
            @Header("Authorization") String token,
            @Body Map<String, Boolean> body
    );
}

