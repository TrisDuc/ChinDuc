package com.xoso.chinduc.xosochinduc.publish;

/**
 * Phát metric tuỳ chỉnh cho CloudWatch bằng Embedded Metric Format (EMF): chỉ cần in một dòng JSON ra stdout của Lambda,
 * CloudWatch tự tách thành metric trong namespace {@code XoSoChinDuc} (dimension {@code Task}). Không cần thêm thư viện hay quyền IAM.
 *
 * <p>Tên metric dùng trong hệ thống: {@code ApiError}, {@code RegionIncompleteAtWindowEnd}, {@code PublishedPrizes},
 * {@code BackfillIncompleteDay}, {@code BackfillDaysDone}. Tên và dimension là hằng số của chương trình (không nhận từ người dùng).
 */
public final class Metrics {

    static final String NAMESPACE = "XoSoChinDuc";

    private Metrics() {
    }

    public static void count(String name, String task, long value) {
        System.out.println(json(name, task, value, System.currentTimeMillis()));
    }

    static String json(String name, String task, long value, long timestampMillis) {
        return "{\"_aws\":{\"Timestamp\":" + timestampMillis
                + ",\"CloudWatchMetrics\":[{\"Namespace\":\"" + NAMESPACE + "\",\"Dimensions\":[[\"Task\"]],"
                + "\"Metrics\":[{\"Name\":\"" + name + "\",\"Unit\":\"Count\"}]}]},"
                + "\"Task\":\"" + task + "\",\"" + name + "\":" + value + "}";
    }
}
