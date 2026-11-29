-- Save before and after; counts alone cannot prove identity/relationship preservation.
-- Select prototype_hub_table_prefix=protohub_ before V15; the default reads current p_* tables.
\ir prototype-hub-table-names.sql
-- Identity, accepted credential/sequence and durable sweep cursors must survive a quiescent backup/restore.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_installation_table')) IS NOT NULL AS prototype_hub_has_installation \gset
\if :prototype_hub_has_installation
SELECT 'installation',count(*),md5(coalesce(jsonb_agg(to_jsonb(i) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_installation_table" i;
\endif
SELECT 'projects', count(*), md5(coalesce(string_agg(id, ',' ORDER BY id),'')) FROM :"prototype_hub_project_table";
SELECT 'versions', count(*), md5(coalesce(string_agg(id||':'||project_id, ',' ORDER BY id),'')) FROM :"prototype_hub_version_table";
SELECT 'shares', count(*), md5(coalesce(string_agg(id||':'||project_id||':'||version_id, ',' ORDER BY id),'')) FROM :"prototype_hub_share_table";

-- Compare stable ownership separately from expected short-session issuance/pruning.
-- Only hashes/counts are emitted; never print capability tokens or the full private rows.
SELECT count(*)=2 AS prototype_hub_has_ownership FROM information_schema.columns
 WHERE table_schema=current_schema() AND table_name=:'prototype_hub_project_table'
 AND column_name IN ('owner_id','access_epoch') \gset
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_member_table')) IS NOT NULL AS prototype_hub_has_members,
       to_regclass(format('%I.%I',current_schema(),:'prototype_hub_preview_session_table')) IS NOT NULL AS prototype_hub_has_preview_sessions \gset
\if :prototype_hub_has_ownership
SELECT 'project_authorization',count(*),md5(coalesce(jsonb_agg(jsonb_build_array(id,owner_id,access_epoch) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_project_table";
\endif
SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema()
 AND table_name=:'prototype_hub_receipt_table' AND column_name='revision_id') AS prototype_hub_has_receipt_revision \gset
\if :prototype_hub_has_receipt_revision
SELECT 'creation_receipt_revision_bindings',count(*),md5(coalesce(jsonb_agg(
 jsonb_build_array(id,resource_id,revision_id) ORDER BY id)::text,'[]')) FROM :"prototype_hub_receipt_table";
\endif
-- Immutable content and current/share bindings must survive migration and restore.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_revision_table')) IS NOT NULL AS prototype_hub_has_revisions \gset
SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema()
 AND table_name=:'prototype_hub_version_table' AND column_name='current_revision_id') AS prototype_hub_has_current_revision \gset
\if :prototype_hub_has_revisions
SELECT 'revisions',count(*),md5(coalesce(jsonb_agg(to_jsonb(r) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_revision_table" r;
\if :prototype_hub_has_current_revision
SELECT 'current_revision_bindings',count(*),md5(coalesce(jsonb_agg(
 jsonb_build_array(id,project_id,current_revision_id,storage_path,entry_file) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_version_table";
\endif
SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema()
 AND table_name=:'prototype_hub_share_table' AND column_name='revision_id') AS prototype_hub_has_share_revision \gset
\if :prototype_hub_has_share_revision
SELECT 'share_revision_bindings',count(*),md5(coalesce(jsonb_agg(
 jsonb_build_array(id,project_id,version_id,revision_id) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_share_table";
SELECT count(*)=3 AS prototype_hub_has_share_lifecycle FROM information_schema.columns
 WHERE table_schema=current_schema() AND table_name=:'prototype_hub_share_table'
 AND column_name IN ('revision_mode','revoked','config_version') \gset
\if :prototype_hub_has_share_lifecycle
-- Hash the complete private record: policy, revocation, version and rotated secrets must all survive restore.
SELECT 'share_lifecycle',count(*),md5(coalesce(jsonb_agg(to_jsonb(s) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_share_table" s;
\endif
\endif
\endif
\if :prototype_hub_has_members
SELECT 'project_members',count(*),md5(coalesce(jsonb_agg(to_jsonb(m) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_member_table" m;
\endif
\if :prototype_hub_has_preview_sessions
SELECT 'short_preview_sessions',count(*),md5(coalesce(jsonb_agg(to_jsonb(s) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_preview_session_table" s;
\endif

-- Committed purge tasks bridge the database transaction and retryable file deletion.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_cleanup_table')) IS NOT NULL AS prototype_hub_has_cleanup \gset
\if :prototype_hub_has_cleanup
SELECT 'file_cleanup',count(*),md5(coalesce(jsonb_agg(to_jsonb(c) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_cleanup_table" c;
\endif

-- Deletion status is stable business data: restoring only IDs must not revive access.
-- Old schemas remain diagnosable before EasyORM adds the nullable columns.
SELECT EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema()
 AND table_name=:'prototype_hub_project_table' AND column_name='deleted_time') AS prototype_hub_has_project_deletion,
 EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema()
 AND table_name=:'prototype_hub_version_table' AND column_name='deleted_time') AS prototype_hub_has_version_deletion \gset
\if :prototype_hub_has_project_deletion
SELECT 'project_deletion_state',count(*),md5(coalesce(jsonb_agg(
 jsonb_build_array(id,deleted_time) ORDER BY id)::text,'[]')) FROM :"prototype_hub_project_table";
\endif
\if :prototype_hub_has_version_deletion
SELECT 'version_deletion_state',count(*),md5(coalesce(jsonb_agg(
 jsonb_build_array(id,project_id,deleted_time) ORDER BY id)::text,'[]')) FROM :"prototype_hub_version_table";
\endif

-- Internal page metadata is private and durable; emit full-row hashes, never text or geometry.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_element_description_table')) IS NOT NULL AS prototype_hub_has_element_descriptions \gset
\if :prototype_hub_has_element_descriptions
SELECT 'element_descriptions',count(*),md5(coalesce(jsonb_agg(to_jsonb(d) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_element_description_table" d;
\endif

SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_work_item_table')) IS NOT NULL AS prototype_hub_has_work_items \gset
\if :prototype_hub_has_work_items
SELECT 'work_items',count(*),md5(coalesce(jsonb_agg(to_jsonb(w) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_work_item_table" w;
\endif

-- Fixed-page delivery rows include private reasons and historical assignees; emit only a full-row digest.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_page_delivery_table')) IS NOT NULL AS prototype_hub_has_page_deliveries \gset
\if :prototype_hub_has_page_deliveries
SELECT 'page_deliveries',count(*),md5(coalesce(jsonb_agg(to_jsonb(d) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_page_delivery_table" d;
\endif

-- Access aggregates must be reproducible after restoring the matching whole database.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_share_visit_table')) IS NOT NULL AS prototype_hub_has_share_visits \gset
\if :prototype_hub_has_share_visits
SELECT 'share_visits',count(*),md5(coalesce(jsonb_agg(to_jsonb(v) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_share_visit_table" v;
\endif

-- Complete current business rows, including full receipt fingerprints/timestamps and durable audits.
-- Missing old-schema tables remain visible in the coverage list; this is not a current-release pass.
SELECT 'business_table_coverage',count(*),string_agg(table_name,',' ORDER BY table_name)
 FROM information_schema.tables WHERE table_schema=current_schema() AND table_name IN (
 :'prototype_hub_installation_table',:'prototype_hub_project_table',:'prototype_hub_project_tag_table',:'prototype_hub_project_favorite_table',:'prototype_hub_member_table',:'prototype_hub_preview_session_table',:'prototype_hub_version_table',:'prototype_hub_revision_table',:'prototype_hub_revision_approval_table',:'prototype_hub_work_item_table',:'prototype_hub_element_description_table',:'prototype_hub_page_delivery_table',:'prototype_hub_viewport_check_table',:'prototype_hub_demo_script_table',:'prototype_hub_page_relation_table',:'prototype_hub_page_trace_context_table',:'prototype_hub_page_trace_decision_table',:'prototype_hub_code_mapping_table',:'prototype_hub_token_package_table',:'prototype_hub_usability_study_table',:'prototype_hub_usability_response_table',:'prototype_hub_revision_material_table',:'prototype_hub_revision_video_table',:'prototype_hub_share_table',:'prototype_hub_review_guest_table',:'prototype_hub_review_unverified_guest_table',:'prototype_hub_review_challenge_table',:'prototype_hub_review_session_table',:'prototype_hub_review_rate_table',:'prototype_hub_review_invitation_table',:'prototype_hub_review_thread_table',:'prototype_hub_review_message_table',:'prototype_hub_review_event_table',:'prototype_hub_review_association_table',:'prototype_hub_copy_snapshot_table',:'prototype_hub_copy_entry_table',:'prototype_hub_share_visit_table',:'prototype_hub_receipt_table',:'prototype_hub_cleanup_table');
SELECT format('SELECT %L,count(*),md5(coalesce(jsonb_agg(to_jsonb(r) ORDER BY id)::text,''[]'')) FROM %I.%I r;',
 'business_rows_'||table_name,current_schema(),table_name)
 FROM information_schema.tables WHERE table_schema=current_schema() AND table_name IN (
 :'prototype_hub_installation_table',:'prototype_hub_project_table',:'prototype_hub_project_tag_table',:'prototype_hub_project_favorite_table',:'prototype_hub_member_table',:'prototype_hub_preview_session_table',:'prototype_hub_version_table',:'prototype_hub_revision_table',:'prototype_hub_revision_approval_table',:'prototype_hub_work_item_table',:'prototype_hub_element_description_table',:'prototype_hub_page_delivery_table',:'prototype_hub_viewport_check_table',:'prototype_hub_demo_script_table',:'prototype_hub_page_relation_table',:'prototype_hub_page_trace_context_table',:'prototype_hub_page_trace_decision_table',:'prototype_hub_code_mapping_table',:'prototype_hub_token_package_table',:'prototype_hub_usability_study_table',:'prototype_hub_usability_response_table',:'prototype_hub_revision_material_table',:'prototype_hub_revision_video_table',:'prototype_hub_share_table',:'prototype_hub_review_guest_table',:'prototype_hub_review_unverified_guest_table',:'prototype_hub_review_challenge_table',:'prototype_hub_review_session_table',:'prototype_hub_review_rate_table',:'prototype_hub_review_invitation_table',:'prototype_hub_review_thread_table',:'prototype_hub_review_message_table',:'prototype_hub_review_event_table',:'prototype_hub_review_association_table',:'prototype_hub_copy_snapshot_table',:'prototype_hub_copy_entry_table',:'prototype_hub_share_visit_table',:'prototype_hub_receipt_table',:'prototype_hub_cleanup_table') ORDER BY table_name
\gexec

-- Plain-text manual observations remain private; emit a complete-row digest only.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_viewport_check_table')) IS NOT NULL AS prototype_hub_has_viewport_checks \gset
\if :prototype_hub_has_viewport_checks
SELECT 'viewport_checks',count(*),md5(coalesce(jsonb_agg(to_jsonb(w) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_viewport_check_table" w;
\endif

-- Source declarations remain private; preserve a full-row digest without printing source text.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_revision_material_table')) IS NOT NULL AS prototype_hub_has_revision_materials \gset
\if :prototype_hub_has_revision_materials
SELECT 'revision_materials',count(*),md5(coalesce(jsonb_agg(to_jsonb(m) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_revision_material_table" m;
\endif

-- Formal decisions contain private author/note snapshots; expose only full-row hashes.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_revision_approval_table')) IS NOT NULL AS prototype_hub_has_revision_approvals \gset
\if :prototype_hub_has_revision_approvals
SELECT 'revision_approvals',count(*),md5(coalesce(jsonb_agg(to_jsonb(a) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_revision_approval_table" a;
\endif

-- Ordered demo steps and every private field survive backups; emit only full-row digests.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_demo_script_table')) IS NOT NULL AS prototype_hub_has_demo_scripts \gset
\if :prototype_hub_has_demo_scripts
SELECT 'demo_scripts',count(*),md5(coalesce(jsonb_agg(to_jsonb(d) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_demo_script_table" d;
\endif

-- Shared labels, cover strings and private preference state stay private; hash complete rows.
SELECT count(*)=3 AS prototype_hub_has_organization_columns FROM information_schema.columns
 WHERE table_schema=current_schema() AND table_name=:'prototype_hub_project_table'
 AND column_name IN ('group_name','archived_time','organization_version') \gset
\if :prototype_hub_has_organization_columns
SELECT 'project_organization',count(*),md5(coalesce(jsonb_agg(to_jsonb(p) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_project_table" p;
\endif
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_project_tag_table')) IS NOT NULL AS prototype_hub_has_project_tags,
 to_regclass(format('%I.%I',current_schema(),:'prototype_hub_project_favorite_table')) IS NOT NULL AS prototype_hub_has_project_favorites \gset
\if :prototype_hub_has_project_tags
SELECT 'project_tags',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_project_tag_table" t;
\endif
\if :prototype_hub_has_project_favorites
SELECT 'project_favorites',count(*),md5(coalesce(jsonb_agg(to_jsonb(f) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_project_favorite_table" f;
\endif

-- Preserve private pointer versions, decisions and ordered JSON by hashing complete rows.
-- Page tracing is optional for historical schemas, but partial graphs fail closed.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_page_relation_table')) IS NOT NULL AS prototype_hub_has_page_relations,
 to_regclass(format('%I.%I',current_schema(),:'prototype_hub_page_trace_context_table')) IS NOT NULL AS prototype_hub_has_page_trace_contexts,
 to_regclass(format('%I.%I',current_schema(),:'prototype_hub_page_trace_decision_table')) IS NOT NULL AS prototype_hub_has_page_trace_decisions \gset
SELECT (:'prototype_hub_has_page_relations'::boolean AND :'prototype_hub_has_page_trace_contexts'::boolean
 AND :'prototype_hub_has_page_trace_decisions'::boolean) AS prototype_hub_has_page_traceability,
 (:'prototype_hub_has_page_relations'::boolean OR :'prototype_hub_has_page_trace_contexts'::boolean
 OR :'prototype_hub_has_page_trace_decisions'::boolean) AS prototype_hub_has_page_traceability_parts \gset
\if :prototype_hub_has_page_relations
SELECT 'page_relation',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_page_relation_table" t;
\endif
\if :prototype_hub_has_page_trace_contexts
SELECT 'page_trace_context',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_page_trace_context_table" t;
\endif
\if :prototype_hub_has_page_trace_decisions
SELECT 'page_trace_decision',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_page_trace_decision_table" t;
\endif

-- Code paths and snippets remain private: only complete-row counts/hashes leave this query.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_code_mapping_table')) IS NOT NULL AS prototype_hub_has_code_mappings \gset
\if :prototype_hub_has_code_mappings
SELECT 'component_code_mapping',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_code_mapping_table" t;
\endif

-- Hash complete retained package metadata without printing private source or token contents.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_token_package_table')) IS NOT NULL AS prototype_hub_has_token_packages \gset
\if :prototype_hub_has_token_packages
SELECT 'design_token_package',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_token_package_table" t;
\endif

-- Research content and response feedback remain private; compare only whole-row hashes.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_usability_study_table')) IS NOT NULL AS prototype_hub_has_usability_studies,
 to_regclass(format('%I.%I',current_schema(),:'prototype_hub_usability_response_table')) IS NOT NULL AS prototype_hub_has_usability_responses \gset
\if :prototype_hub_has_usability_studies
SELECT 'usability_study',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_usability_study_table" t;
\endif
\if :prototype_hub_has_usability_responses
SELECT 'usability_response',count(*),md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_usability_response_table" t;
\endif

-- Fixed-revision videos include private notes and caption metadata: emit full-row hashes only.
SELECT to_regclass(format('%I.%I',current_schema(),:'prototype_hub_revision_video_table')) IS NOT NULL AS prototype_hub_has_revision_videos \gset
\if :prototype_hub_has_revision_videos
SELECT 'revision_videos',count(*),md5(coalesce(jsonb_agg(to_jsonb(v) ORDER BY id)::text,'[]'))
 FROM :"prototype_hub_revision_video_table" v;
\endif
