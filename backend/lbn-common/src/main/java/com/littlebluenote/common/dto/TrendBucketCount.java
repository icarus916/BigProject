package com.littlebluenote.common.dto;

public class TrendBucketCount {
    private String bucket;
    private Long total;

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }
}
