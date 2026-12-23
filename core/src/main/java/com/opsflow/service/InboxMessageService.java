package com.opsflow.service;

import com.opsflow.api.dto.InboxMessageDTO;
import com.opsflow.api.dto.InboxMessageDraft;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface InboxMessageService {

    /**
     * 给一批用户各发一条站内信（与业务无关，内容由调用方组装）。空用户名会被跳过。
     */
    void send(Collection<String> usernames, InboxMessageDraft draft);

    /**
     * 流水线构建/发布结果站内信，发给触发人。
     *
     * @param username   接收人用户名
     * @param buildJobId 构建任务 ID（写入 bizId）
     */
    void sendPipelineResult(String username, String title, String content, String buildJobId);

    List<InboxMessageDTO> listMine(String username, Boolean unreadOnly, int limit);

    long countUnread(String username);

    void markRead(Long id, String username);

    void markAllRead(String username);

    void markReadByBiz(String username, String bizType, String bizId);

    /**
     * 分页查询自己的站内信（「我的消息」页）。
     *
     * @param page     从 1 开始，空或小于 1 按 1
     * @param size     空或小于 1 按 20，大于 100 按 100
     * @param readFlag 空为全部，0 未读，1 已读
     * @param msgType  空为全部，否则精确匹配
     * @param keyword  标题或内容包含，最长 50 字
     * @return {total, page, size, records}，按时间倒序
     */
    Map<String, Object> pageMine(String username, Integer page, Integer size, Integer readFlag,
                                 String msgType, String keyword);

    /** 把自己的这些未读消息标为已读（最多 200 个），返回实际改动条数 */
    int markReadByIds(String username, List<Long> ids);

    /** 删除自己的这些消息（最多 200 个，未读也删），返回删除条数 */
    int deleteByIds(String username, List<Long> ids);

    /** 删除自己的全部已读消息，返回删除条数 */
    int clearRead(String username);

    /** 删除某个用户名的全部站内信（删除用户时调用，否则新建同名账号会看到旧账号的站内信） */
    void removeAllOf(String username);

    /** 站内信收件人从旧用户名改为新用户名（修改用户名时调用） */
    void renameRecipient(String oldUsername, String newUsername);
}
