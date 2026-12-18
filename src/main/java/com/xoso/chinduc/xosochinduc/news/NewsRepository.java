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
                out.add(fromItem(item));
            }
            lastKey = res.lastEvaluatedKey();
        } while (lastKey != null && !lastKey.isEmpty());

        out.sort(Comparator.comparing(NewsArticle::createdAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return out;
    }

    public NewsArticle findBySlug(String slug) {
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
        item.put("likes", AttributeValue.fromN(Long.toString(Math.max(0L, article.likes()))));
        item.put("dislikes", AttributeValue.fromN(Long.toString(Math.max(0L, article.dislikes()))));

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

    /** Cập nhật bộ đếm Like/Dislike nguyên tử (atomic) trong DynamoDB. */
    public long[] updateReactions(String slug, int deltaLikes, int deltaDislikes) {
        if (deltaLikes == 0 && deltaDislikes == 0) {
            NewsArticle cur = findBySlug(slug);
            return cur == null ? null : new long[]{cur.likes(), cur.dislikes()};
        }
        UpdateItemResponse res = ddb.updateItem(UpdateItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("slug", AttributeValue.fromS(slug)))
                .conditionExpression("attribute_exists(slug)")
                .updateExpression("ADD likes :dl, dislikes :dd")
                .expressionAttributeValues(Map.of(
                        ":dl", AttributeValue.fromN(Integer.toString(deltaLikes)),
                        ":dd", AttributeValue.fromN(Integer.toString(deltaDislikes))
                ))
                .returnValues(ReturnValue.ALL_NEW)
                .build());

        Map<String, AttributeValue> attrs = res.attributes();
        long likes = Math.max(0L, num(attrs, "likes"));
        long dislikes = Math.max(0L, num(attrs, "dislikes"));
        return new long[]{likes, dislikes};
    }

    private static NewsArticle fromItem(Map<String, AttributeValue> m) {
        return new NewsArticle(
                str(m, "slug"),
                str(m, "title"),
                str(m, "summary"),
                str(m, "coverUrl"),
                str(m, "contentHtml"),
                str(m, "createdAt"),
                str(m, "updatedAt"),
                Math.max(0L, num(m, "likes")),
                Math.max(0L, num(m, "dislikes"))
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
