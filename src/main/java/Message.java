import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Message {
    private int id;
    private int chatId;
    private int senderId;
    private String senderName;
    private String content;
    private boolean isDeleted;
    private LocalDateTime createdAt;
    private User sender;
    private boolean hasFile;
    private String fileName;
    private String fileType;
    private String fileUrl;
    private long fileSize;

    public record Reaction(String emoji, int count, boolean mine) {}

    private Integer replyToId;
    private LocalDateTime editedAt;
    private final List<Reaction> reactions = new ArrayList<>();

    public Integer getReplyToId() { return replyToId; }
    public void setReplyToId(Integer replyToId) { this.replyToId = replyToId; }
    @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    public LocalDateTime getEditedAt() { return editedAt; }
    public void setEditedAt(LocalDateTime editedAt) { this.editedAt = editedAt; }
    public List<Reaction> getReactions() { return reactions; }

    public Message() {
        this.createdAt = LocalDateTime.now();
        this.isDeleted = false;
    }

    public Message(int chatId, int senderId, String content) {
        this();
        this.chatId = chatId;
        this.senderId = senderId;
        this.content = content;
    }

    public Message(int id, int chatId, int senderId, String senderName, String content,
                   boolean isDeleted, LocalDateTime createdAt) {
        this.id = id;
        this.chatId = chatId;
        this.senderId = senderId;
        this.senderName = senderName;
        this.content = content;
        this.isDeleted = isDeleted;
        this.createdAt = createdAt;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public int getChatId() { return chatId; }
    public void setChatId(int chatId) { this.chatId = chatId; }

    public int getSenderId() { return senderId; }
    public void setSenderId(int senderId) { this.senderId = senderId; }

    public String getSenderName() { return senderName; }
    public void setSenderName(String senderName) { this.senderName = senderName; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public boolean isDeleted() { return isDeleted; }
    public void setDeleted(boolean deleted) { isDeleted = deleted; }

    @com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public User getSender() { return sender; }
    public void setSender(User sender) { this.sender = sender; }

    public String getDisplayContent() {
        if (isDeleted) {
            return "Сообщение удалено";
        }
        if (hasFile) {
            return "Файл: " + fileName;
        }
        return content;
    }

    public boolean canDelete(int userId) {
        return senderId == userId && !isDeleted;
    }

    public boolean canReport(int userId) {
        return senderId != userId && !isDeleted;
    }

    public boolean isHasFile() { return hasFile; }
    public void setHasFile(boolean hasFile) { this.hasFile = hasFile; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }

    public String getFileUrl() { return fileUrl; }
    public void setFileUrl(String fileUrl) { this.fileUrl = fileUrl; }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public static Builder builder() {
        return new Builder();
    }

    public String getSenderAvatarUrl() {
        if (sender != null && sender.getProfileImage() != null && !sender.getProfileImage().isEmpty()) {
            return "/api/files/" + sender.getProfileImage();
        }
        return "/images/default-avatar.png";
    }

    public static class Builder {
        private int id;
        private int chatId;
        private int senderId;
        private String senderName;
        private String content;
        private boolean isDeleted;
        private LocalDateTime createdAt;

        public Builder id(int id) { this.id = id; return this; }
        public Builder chatId(int chatId) { this.chatId = chatId; return this; }
        public Builder senderId(int senderId) { this.senderId = senderId; return this; }
        public Builder senderName(String senderName) { this.senderName = senderName; return this; }
        public Builder content(String content) { this.content = content; return this; }
        public Builder isDeleted(boolean isDeleted) { this.isDeleted = isDeleted; return this; }
        public Builder createdAt(LocalDateTime createdAt) { this.createdAt = createdAt; return this; }

        public Message build() {
            return new Message(id, chatId, senderId, senderName, content, isDeleted, createdAt);
        }
    }
}
