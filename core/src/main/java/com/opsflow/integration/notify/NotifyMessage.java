package com.opsflow.integration.notify;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 与通道无关的通知内容，由各通知通道（如企业版的外部通知）转成自己的消息格式。
 */
@Data
public class NotifyMessage {

    /** 标题 */
    private String title;

    /** 结果：true 成功 / false 失败 / null 中性（测试消息、流水线里的自定义通知） */
    private Boolean success;

    /** 按顺序展示的 标签 → 值 */
    private Map<String, String> fields = new LinkedHashMap<>();

    /** 附加正文（失败原因、自定义内容），可空 */
    private String detail;

    /** 跳转地址，可空 */
    private String linkUrl;

    /** 要在群里 @ 的人，可空；各通道转成自己的写法 */
    private Mention mention;

    /** 群消息里单独的一行，如「构建人：@张三」 */
    @Data
    public static final class Mention {
        /** 这一行的标签，如 构建人、负责人 */
        private final String label;
        /** 没有平台用户 ID 时显示的姓名 */
        private final String name;
        /** 通道所在平台的用户 ID；为空时只显示姓名，不 @ */
        private final String externalId;
    }

    /** 同样的内容，换一个要 @ 的人：不同通道的 @ 设置和平台用户 ID 不一样，不能共用一个对象 */
    public NotifyMessage withMention(Mention who) {
        NotifyMessage copy = new NotifyMessage();
        copy.title = title;
        copy.success = success;
        copy.fields = new LinkedHashMap<>(fields);
        copy.detail = detail;
        copy.linkUrl = linkUrl;
        copy.mention = who;
        return copy;
    }

    public NotifyMessage field(String label, String value) {
        if (value != null && !value.trim().isEmpty()) {
            fields.put(label, value.trim());
        }
        return this;
    }
}
