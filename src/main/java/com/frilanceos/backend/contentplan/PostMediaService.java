package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.auth.AccessService;
import com.frilanceos.backend.auth.AppSection;
import com.frilanceos.backend.clients.ClientVisibility;
import com.frilanceos.backend.common.exception.ApiException;
import com.frilanceos.backend.common.security.SecurityUser;
import com.frilanceos.backend.common.storage.FileStorage;
import com.frilanceos.backend.common.tenant.TenantContext;
import com.frilanceos.backend.contentplan.dto.ContentPlanResponse.PostMediaDto;
import com.frilanceos.backend.targets.CreativeFiles;
import com.frilanceos.backend.targets.TargetCreativeService;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Pictures and videos on a post. The same file rules as ad creatives
 * ({@link CreativeFiles}): the extension picks the type, the leading bytes
 * must prove it, and nothing scriptable is allowed. Reaching a post's media
 * is reaching the post: Content access plus a client the member may see.
 */
@Service
public class PostMediaService {

    /** Instagram takes up to 20 slides in a carousel. */
    static final int MAX_MEDIA_PER_POST = 20;
    static final String UNSUPPORTED_TYPE_CODE = "UNSUPPORTED_FILE_TYPE";
    static final String FILE_TOO_LARGE_CODE = "FILE_TOO_LARGE";
    static final String TOO_MANY_FILES_CODE = "TOO_MANY_FILES";

    private final PostRepository postRepository;
    private final PostMediaRepository mediaRepository;
    private final ClientVisibility clientVisibility;
    private final AccessService accessService;
    private final FileStorage fileStorage;

    public PostMediaService(PostRepository postRepository, PostMediaRepository mediaRepository,
                            ClientVisibility clientVisibility, AccessService accessService,
                            FileStorage fileStorage) {
        this.postRepository = postRepository;
        this.mediaRepository = mediaRepository;
        this.clientVisibility = clientVisibility;
        this.accessService = accessService;
        this.fileStorage = fileStorage;
    }

    /** What serving a file needs: the bytes and how to present them. */
    public record Content(Resource content, String name, String contentType) {
    }

    @Transactional
    public PostMediaDto upload(SecurityUser currentUser, UUID postId, MultipartFile upload) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = visiblePost(currentUser, postId);
        if (upload == null || upload.isEmpty()) {
            throw ApiException.badRequest("File is empty");
        }
        long existing = mediaRepository.countByPostId(post.getId());
        if (existing >= MAX_MEDIA_PER_POST) {
            throw ApiException.badRequest("A post holds at most " + MAX_MEDIA_PER_POST + " files")
                    .withCode(TOO_MANY_FILES_CODE);
        }

        String originalName = TargetCreativeService.displayName(upload.getOriginalFilename());
        byte[] header;
        try (InputStream in = upload.getInputStream()) {
            header = in.readNBytes(CreativeFiles.HEADER_BYTES);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        CreativeFiles.Type type = CreativeFiles.verified(originalName, header)
                .orElseThrow(() -> ApiException.badRequest("This file type is not allowed")
                        .withCode(UNSUPPORTED_TYPE_CODE));
        if (upload.getSize() > CreativeFiles.maxBytes(type.kind())) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "File is too large", FILE_TOO_LARGE_CODE);
        }

        String key;
        try (InputStream content = upload.getInputStream()) {
            key = fileStorage.store(content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        StoredFiles.deleteUnlessCommitted(fileStorage, key);

        PostMedia media = mediaRepository.save(new PostMedia(post.getOwnerId(), post.getId(), post.getClientId(),
                type.kind(), originalName, type.contentType(), upload.getSize(), key, (int) existing));
        return ContentPlanService.toMediaDto(media);
    }

    @Transactional(readOnly = true)
    public Content content(SecurityUser currentUser, UUID postId, UUID mediaId) {
        accessService.requireView(currentUser, AppSection.CONTENT);
        Post post = visiblePost(currentUser, postId);
        PostMedia media = mediaOf(post, mediaId);
        return contentOf(media);
    }

    @Transactional
    public void delete(SecurityUser currentUser, UUID postId, UUID mediaId) {
        accessService.requireEdit(currentUser, AppSection.CONTENT);
        Post post = visiblePost(currentUser, postId);
        PostMedia media = mediaOf(post, mediaId);
        mediaRepository.delete(media);
        StoredFiles.deleteAfterCommit(fileStorage, media.getStorageKey());
    }

    /** For the client cabinet, which has already checked the post is the link's to show. */
    public Content contentOf(PostMedia media) {
        return new Content(fileStorage.load(media.getStorageKey()), media.getOriginalName(), media.getContentType());
    }

    /**
     * Called when a client is deleted for good: the post rows go with the client,
     * the bytes would not. Takes ids, because the client is already in the trash.
     */
    @Transactional(readOnly = true)
    public void deleteStoredFilesOf(UUID ownerId, UUID clientId) {
        List<PostMedia> media = mediaRepository.findByOwnerIdAndClientId(ownerId, clientId);
        media.forEach(item -> StoredFiles.deleteAfterCommit(fileStorage, item.getStorageKey()));
    }

    private Post visiblePost(SecurityUser currentUser, UUID postId) {
        Post post = postRepository.findById(postId)
                .filter(candidate -> candidate.getOwnerId().equals(TenantContext.currentTenantId()))
                .orElseThrow(() -> ApiException.notFound("Post not found"));
        try {
            clientVisibility.findVisibleOrThrow(currentUser, post.getClientId());
        } catch (ApiException e) {
            throw ApiException.notFound("Post not found");
        }
        return post;
    }

    private PostMedia mediaOf(Post post, UUID mediaId) {
        return mediaRepository.findById(mediaId)
                .filter(media -> media.getPostId().equals(post.getId()))
                .orElseThrow(() -> ApiException.notFound("File not found"));
    }
}
