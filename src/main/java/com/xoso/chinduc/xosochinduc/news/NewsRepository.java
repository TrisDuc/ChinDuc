package com.xoso.chinduc.xosochinduc.news;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Truy cập bảng DynamoDB {@code xoso-chinduc-news} (chế độ PAY_PER_REQUEST — không tốn phí khi không dùng).
 */
public class NewsRepository {

    /**
     * Bản ghi bình chọn cũ của tính năng Like/Dislike đã gỡ (khoá slug bắt đầu bằng "vote#"). Không còn được tạo mới, nhưng nếu còn
     * sót trong bảng thì luôn bị loại khỏi danh sách bài để không bị đọc nhầm thành bài viết.
     */
    static final String VOTE_PREFIX = "vote#";

    private final DynamoDbClient ddb;
    private final String tableName;

    public NewsRepository(DynamoDbClient ddb, String tableName) {
        this.ddb = ddb;
        this.tableName = tableName;
    }

    public List<NewsArticle> listAll() {
        List<NewsArticle> out = new ArrayList<>();
        Map<String, AttributeValue> lastKey = null;
        do {
            ScanRequest.Builder req = ScanRequest.builder().tableName(tableName);
            if (lastKey != null && !lastKey.isEmpty()) {
                req.exclusiveStartKey(lastKey);
            }
            var res = ddb.scan(req.build());
            for (Map<String, AttributeValue> item : res.items()) {
                if (str(item, "slug").startsWith(VOTE_PREFIX)) {
                    continue;                  // bản ghi bình chọn, không phải bài viết
                }
                out.add(fromItem(item));
            }
            lastKey = res.lastEvaluatedKey();
        } while (lastKey != null && !lastKey.isEmpty());

        out.sort(Comparator.comparing(NewsArticle::createdAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    public NewsArticle findBySlug(String slug) {
        if (slug == null || slug.startsWith(VOTE_PREFIX)) {
            return null;
        }
        var res = ddb.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("slug", AttributeValue.fromS(slug)))
                .build());
        if (!res.hasItem() || res.item().isEmpty()) {
            return null;
        }
        return fromItem(res.item());
    }

    public void save(NewsArticle article) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("slug", AttributeValue.fromS(article.slug()));
        item.put("title", AttributeValue.fromS(article.title()));
        item.put("summary", AttributeValue.fromS(article.summary() != null ? article.summary() : ""));
        item.put("coverUrl", AttributeValue.fromS(article.coverUrl() != null ? article.coverUrl() : ""));
        item.put("contentHtml", AttributeValue.fromS(article.contentHtml() != null ? article.contentHtml() : ""));
        item.put("createdAt", AttributeValue.fromS(article.createdAt()));
        item.put("updatedAt", AttributeValue.fromS(article.updatedAt()));

        ddb.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                .build());
    }

    public void delete(String slug) {
        ddb.deleteItem(DeleteItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("slug", AttributeValue.fromS(slug)))
                .build());
    }

    private static NewsArticle fromItem(Map<String, AttributeValue> m) {
        return new NewsArticle(
                str(m, "slug"),
                str(m, "title"),
                str(m, "summary"),
                str(m, "coverUrl"),
                str(m, "contentHtml"),
                str(m, "createdAt"),
                str(m, "updatedAt")
        );
    }

    private static String str(Map<String, AttributeValue> m, String key) {
        AttributeValue v = m.get(key);
        return v != null && v.s() != null ? v.s() : "";
    }

    private static long num(Map<String, AttributeValue> m, String key) {
        AttributeValue v = m.get(key);
        if (v == null || v.n() == null) return 0L;
        try {
            return Long.parseLong(v.n());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
