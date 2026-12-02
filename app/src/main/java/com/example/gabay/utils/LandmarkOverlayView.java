package com.example.gabay.utils;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import java.util.List;

public class LandmarkOverlayView extends View {
    private List<List<NormalizedLandmark>> allHandLandmarks;
    private List<NormalizedLandmark> poseLandmarks;
    private boolean isFrontCamera = false;
    private Paint landmarkPaint;
    private Paint connectionPaint;

    public LandmarkOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        landmarkPaint = new Paint();
        landmarkPaint.setColor(Color.parseColor("#00E5FF")); // Cyan neon
        landmarkPaint.setStyle(Paint.Style.FILL);
        landmarkPaint.setAntiAlias(true);

        connectionPaint = new Paint();
        connectionPaint.setColor(Color.parseColor("#00E5FF"));
        connectionPaint.setStyle(Paint.Style.STROKE);
        connectionPaint.setStrokeWidth(4f);
        connectionPaint.setAntiAlias(true);
    }

    public void setLandmarks(List<List<NormalizedLandmark>> handLmsList, List<NormalizedLandmark> poseLms, boolean isFrontCamera) {
        this.allHandLandmarks = handLmsList;
        this.poseLandmarks = poseLms;
        this.isFrontCamera = isFrontCamera;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();

        if (allHandLandmarks != null) {
            for (List<NormalizedLandmark> handLandmarks : allHandLandmarks) {
                if (handLandmarks == null) continue;
                for (NormalizedLandmark lm : handLandmarks) {
                    float cx = (isFrontCamera ? (1.0f - lm.x()) : lm.x()) * w;
                    float cy = lm.y() * h;
                    canvas.drawCircle(cx, cy, 6f, landmarkPaint);
                }
                int[][] connections = {
                    {0,1},{1,2},{2,3},{3,4},
                    {0,5},{5,6},{6,7},{7,8},
                    {5,9},{9,10},{10,11},{11,12},
                    {9,13},{13,14},{14,15},{15,16},
                    {13,17},{17,18},{18,19},{19,20},
                    {0,17}
                };
                for (int[] conn : connections) {
                    if (conn[0] < handLandmarks.size() && conn[1] < handLandmarks.size()) {
                        NormalizedLandmark p1 = handLandmarks.get(conn[0]);
                        NormalizedLandmark p2 = handLandmarks.get(conn[1]);
                        float x1 = (isFrontCamera ? (1.0f - p1.x()) : p1.x()) * w;
                        float y1 = p1.y() * h;
                        float x2 = (isFrontCamera ? (1.0f - p2.x()) : p2.x()) * w;
                        float y2 = p2.y() * h;
                        canvas.drawLine(x1, y1, x2, y2, connectionPaint);
                    }
                }
            }
        }

        if (poseLandmarks != null && !poseLandmarks.isEmpty()) {
            for (NormalizedLandmark lm : poseLandmarks) {
                float cx = (isFrontCamera ? (1.0f - lm.x()) : lm.x()) * w;
                float cy = lm.y() * h;
                canvas.drawCircle(cx, cy, 5f, landmarkPaint);
            }
        }
    }
}
