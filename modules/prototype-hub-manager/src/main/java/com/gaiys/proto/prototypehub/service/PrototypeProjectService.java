package com.gaiys.proto.prototypehub.service;

import com.gaiys.proto.prototypehub.entity.PrototypeProjectEntity;
import com.gaiys.proto.prototypehub.exception.PrototypeHubException;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentCatalog;
import com.gaiys.proto.prototypehub.service.content.PrototypeContentProvider;
import com.gaiys.proto.prototypehub.service.license.PrototypeEntitlementProvider;
import com.gaiys.proto.prototypehub.web.request.ProjectRequest;
import com.gaiys.proto.prototypehub.web.response.CapacityUsage;
import com.gaiys.proto.prototypehub.web.response.ProjectUsageResponse;
import java.util.List;
import java.util.UUID;
import lombok.AllArgsConstructor;
import org.hswebframework.ezorm.rdb.mapping.ReactiveQuery;
import org.hswebframework.web.crud.service.GenericReactiveCrudService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

/**
 * 管理项目元信息及部署的实际用量。
 *
 * <p>创建时在安装行锁内校验容量并持久化回执；软删除及访问撤销由删除服务协调，文件引用继续保留。
 */
@Service
@AllArgsConstructor
public class PrototypeProjectService
        extends GenericReactiveCrudService<PrototypeProjectEntity, String> {
    private final PrototypeInstallationService installations;
    private final PrototypeCreationReceiptService receipts;
    private final TransactionalOperator transactions;
    private final PrototypeProjectAccessService access;
    private final PrototypeEntitlementProvider entitlements;

    private final PrototypeContentCatalog content = new PrototypeContentCatalog();

    @Autowired(required = false)
    void contentProviders(List<PrototypeContentProvider> providers) {
        content.register(providers);
    }

    public List<PrototypeContentCatalog.Type> projectTypes() {
        return content.types();
    }

    /** 业务读取排除软删；原始仓储仍供授权谱系维护与文件引用检查使用。 */
    public ReactiveQuery<PrototypeProjectEntity> activeQuery() {
        return createQuery().isNull(PrototypeProjectEntity::getDeletedTime);
    }

    public Mono<PrototypeProjectEntity> findActiveById(String id) {
        return activeQuery().where(PrototypeProjectEntity::getId, id).fetchOne();
    }

    public Mono<PrototypeProjectEntity> requireById(String id) {
        return findActiveById(id)
                .switchIfEmpty(Mono.error(() -> PrototypeHubException.missing("project")));
    }

    public Mono<PrototypeProjectEntity> create(ProjectRequest input, String actor) {
        return create(input, actor, null);
    }

    /** 安装行锁覆盖回执、实际用量和插入，不同副本争抢最后一个名额也只会成功一次。 */
    public Mono<PrototypeProjectEntity> create(ProjectRequest input, String actor, String key) {
        return Mono.defer(
                () -> {
                    String projectType = PrototypeContentCatalog.canonical(input.projectType());
                    content.require(projectType);
                    var request = creationRequest(input, actor, key);
                    return access.lockActiveUsers(actor)
                            .then(installations.lock())
                            .then(
                                    receipts.replay(
                                            request,
                                            id ->
                                                    findActiveById(id)
                                                            .flatMap(
                                                                    project ->
                                                                            access.requireProject(
                                                                                            id,
                                                                                            PrototypeProjectAccessService
                                                                                                    .Action
                                                                                                    .EDIT)
                                                                                    .thenReturn(
                                                                                            project))))
                            .switchIfEmpty(
                                    Mono.defer(() -> createWithinCapacity(input, actor, request)))
                            .as(transactions::transactional);
                });
    }

    PrototypeCreationReceiptService.Request creationRequest(
            ProjectRequest input, String actor, String key) {
        String type = PrototypeContentCatalog.canonical(input.projectType());
        // Published prototype receipts have exactly three fields; explicit/omitted prototype
        // must retain those same bytes. New content types add their discriminator once.
        String[] fields =
                "prototype".equals(type)
                        ? new String[] {input.name().trim(), input.description(), input.cover()}
                        : new String[] {
                            input.name().trim(), input.description(), input.cover(), type
                        };
        return receipts.request(actor, "create-project", "", key, fields);
    }

    /** 项目根保留到自动清理完数据及文件；软删、待清理和清理失败均继续占额。 */
    public Mono<Long> countForCapacity() {
        return createQuery().count().map(Number::longValue);
    }

    /** 用量只读真实数据；超过上限的既有库仍可启动、查看、修改和删除。 */
    public Mono<ProjectUsageResponse> usage() {
        return entitlements
                .current()
                .flatMap(
                        status ->
                                countForCapacity()
                                        .map(
                                                used ->
                                                        new ProjectUsageResponse(
                                                                status.installationId(),
                                                                CapacityUsage.from(
                                                                        used,
                                                                        status.enforcedCapacity()
                                                                                .projectLimit()))));
    }

    private Mono<PrototypeProjectEntity> createWithinCapacity(
            ProjectRequest input, String actor, PrototypeCreationReceiptService.Request request) {
        PrototypeProjectCoverService.validateRequest(input.cover(), null);
        return requireCapacity()
                .then(
                        Mono.defer(
                                () -> {
                                    PrototypeProjectEntity project = new PrototypeProjectEntity();
                                    project.setId(UUID.randomUUID().toString().replace("-", ""));
                                    project.setProjectType(
                                            PrototypeContentCatalog.canonical(input.projectType()));
                                    project.setCreatorId(actor);
                                    project.setOwnerId(actor);
                                    project.setAccessEpoch(UUID.randomUUID().toString());
                                    project.setCreateTime(System.currentTimeMillis());
                                    apply(project, input, actor);
                                    return insert(project)
                                            .then(receipts.record(request, project.getId()))
                                            .thenReturn(project);
                                }));
    }

    /** 新建在安装行锁内检查全部项目根；恢复已有根不增加用量。 */
    public Mono<Void> requireCapacity() {
        return entitlements
                .current()
                .flatMap(
                        status ->
                                countForCapacity()
                                        .flatMap(
                                                used -> {
                                                    int limit =
                                                            status.enforcedCapacity()
                                                                    .projectLimit();
                                                    return CapacityUsage.from(used, limit)
                                                                    .canCreate()
                                                            ? Mono.empty()
                                                            : Mono.error(
                                                                    new PrototypeHubException(
                                                                            "error.prototype-hub.project_limit_reached",
                                                                            "PROTOTYPE_HUB_PROJECT_LIMIT_REACHED",
                                                                            409,
                                                                            limit));
                                                }));
    }

    public Mono<PrototypeProjectEntity> update(String id, ProjectRequest input, String actor) {
        return access.lockProject(id)
                .then(access.requireProject(id, PrototypeProjectAccessService.Action.EDIT))
                .map(PrototypeProjectAccessService.Grant::project)
                .flatMap(
                        project -> {
                            if (input.projectType() != null
                                    && !PrototypeContentCatalog.canonical(input.projectType())
                                            .equals(
                                                    PrototypeContentCatalog.canonical(
                                                            project.getProjectType())))
                                throw PrototypeContentCatalog.invalid();
                            PrototypeProjectCoverService.validateRequest(
                                    input.cover(), project.getCover());
                            apply(project, input, actor);
                            return updateById(id, project).thenReturn(project);
                        })
                .as(transactions::transactional);
    }

    private static void apply(PrototypeProjectEntity project, ProjectRequest input, String actor) {
        project.setName(input.name().trim());
        project.setDescription(input.description());
        project.setModifierId(actor);
        project.setModifyTime(System.currentTimeMillis());
    }
}
