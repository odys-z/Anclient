package com.vincent.filepicker.filter.entity;

import android.os.Parcelable;

import io.oz.fpick.AndroidFile;

public class VideoFile extends AndroidFile implements Parcelable {
    private long duration;
    private String thumbnail;

    public long getDuration() {
        return duration;
    }

    public void setDuration(long duration) {
        this.duration = duration;
    }

    public String getThumbnail() {
        return thumbnail;
    }

    public void setThumbnail(String thumbnail) {
        this.thumbnail = thumbnail;
    }
}
