"""Protect immutable history from incomplete storage exports and unsafe repair."""

import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


TOOL = Path(__file__).with_name('audit-storage.py')


class StorageAuditTest(unittest.TestCase):
    def setUp(self):
        self.workspace = tempfile.TemporaryDirectory()
        self.addCleanup(self.workspace.cleanup)
        self.root = Path(self.workspace.name) / 'storage'
        self.paths = {}
        for name in ('r1', 'r2', 'orphan'):
            site = self.root / 'projects/project/versions' / name / 'site'
            site.mkdir(parents=True)
            (site / 'index.html').write_text(name)
            self.paths[name] = site

    def run_audit(self, manifest, repair=False):
        exported = Path(self.workspace.name) / 'references.json'
        exported.write_text(json.dumps(manifest))
        command = [sys.executable, str(TOOL), '--root', str(self.root),
                   '--manifest', str(exported)]
        if repair:
            command += ['--delete-unreferenced', '--offline', '--confirm', str(self.root)]
        return subprocess.run(command, capture_output=True, text=True)

    def entries(self, names):
        return [{'id': 'logical-version', 'projectId': 'project',
                 'storagePath': self.paths[name].relative_to(self.root).as_posix()}
                for name in names]

    def complete(self, entries, errors=0):
        return {'format': 'prototype-hub-storage-references', 'formatVersion': 3,
                'sourceSchema': 'immutable-revisions-review-images-v1', 'referencesComplete': True,
                'receiptReferencesChecked': True, 'imageReferencesChecked': True,
                'coverReferencesChecked': True, 'coverEntries': [],
                'integrityErrors': errors, 'entries': entries, 'imageEntries': []}

    def test_project_cover_is_retained_and_stale_exports_cannot_delete_private_images(self):
        path = self.root / ('projects/project/review-images/' + 'c' * 43 + '/image')
        path.parent.mkdir(parents=True)
        path.write_bytes(b'project cover')
        manifest = dict(self.complete(self.entries(('r1', 'r2'))), formatVersion=8,
                        sourceSchema='immutable-revisions-project-covers-v1',
                        materialReferencesChecked=True, materialEntries=[],
                        tokenPackageEntries=[], videoEntries=[])
        manifest['coverEntries'] = [{'projectId': 'project', 'storagePath': path.relative_to(self.root).as_posix()}]
        stale = dict(manifest)
        del stale['coverReferencesChecked']
        result = self.run_audit(stale, repair=True)
        self.assertEqual(2, result.returncode)
        self.assertIn('coverReferencesChecked', result.stderr)
        self.assertNotIn('format version 3', result.stderr)
        self.assertTrue(self.paths['orphan'].exists())
        self.assertTrue(path.exists())
        self.assertEqual(2, self.run_audit(dict(manifest, formatVersion=7), repair=True).returncode)
        self.assertTrue(path.exists())
        self.assertEqual(0, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(path.exists())
        manifest['coverEntries'][0]['projectId'] = 'other-project'
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(path.exists())

    def test_new_private_materials_require_checked_export_and_preserve_exact_payload(self):
        directory = self.root / 'projects/project/materials/material'
        directory.mkdir(parents=True)
        payload = b'private document'
        (directory / 'content').write_bytes(payload)
        old = self.complete(self.entries(('r1', 'r2')))
        self.assertEqual(2, self.run_audit(old, repair=True).returncode)
        self.assertTrue(directory.exists())
        manifest = dict(old, formatVersion=4, sourceSchema='immutable-revisions-materials-v1',
                        materialReferencesChecked=True, materialEntries=[{
                            'projectId': 'project', 'versionId': 'logical-version', 'revisionId': 'r1',
                            'materialId': 'material', 'materialType': 'document',
                            'storagePath': 'projects/project/materials/material/content',
                            'size': len(payload), 'sha256': hashlib.sha256(payload).hexdigest()}])
        self.assertEqual(0, self.run_audit(manifest, repair=True).returncode)
        self.assertEqual(payload, (directory / 'content').read_bytes())
        (directory / 'content').write_bytes(b'wrong')
        self.assertEqual(1, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(directory.exists())

    def video_manifest(self):
        entries = []
        for kind, payload, name, media_type in (
                ('video', (TOOL.parent / 'fixtures/runtime-video/original.mp4').read_bytes(), 'original.mp4', 'video/mp4'),
                ('caption', b'WEBVTT\r\n\r\n00:00.000 --> 00:01.000\r\nPrivate cue', 'original.vtt', 'text/vtt')):
            path = self.root / ('projects/project/videos/' + kind + '/content')
            path.parent.mkdir(parents=True); path.write_bytes(payload)
            entries.append({'projectId': 'project', 'versionId': 'version', 'revisionId': 'r1', 'videoId': 'video',
                'kind': kind, 'storagePath': str(path.relative_to(self.root)), 'size': len(payload),
                'sha256': hashlib.sha256(payload).hexdigest(), 'format': media_type, 'fileName': name, 'durationMs': 1000})
        return dict(self.complete(self.entries(('r1', 'r2'))), formatVersion=7,
                    sourceSchema='immutable-revisions-videos-v1', materialReferencesChecked=True, materialEntries=[],
                    tokenPackageReferencesChecked=True, tokenPackageEntries=[], usabilityReferencesChecked=True,
                    videoReferencesChecked=True, videoEntries=entries)

    def test_both_video_files_require_complete_graph_before_any_repair_and_keep_original_bytes(self):
        manifest = self.video_manifest()
        for version in (3, 4, 5, 6):
            stale = dict(manifest, formatVersion=version, videoReferencesChecked=False)
            self.assertEqual(2, self.run_audit(stale, repair=True).returncode)
            self.assertTrue(self.paths['orphan'].parent.exists())
        for index in (0, 1):
            path = self.root / manifest['videoEntries'][index]['storagePath']
            original = path.read_bytes(); path.write_bytes(original[:-1] + b'X')
            self.assertEqual(1, self.run_audit(manifest, repair=True).returncode)
            self.assertTrue(self.paths['orphan'].parent.exists())
            path.write_bytes(original)
        orphan = self.root / 'projects/project/videos/orphan'; orphan.mkdir()
        self.assertEqual(0, self.run_audit(manifest, repair=True).returncode)
        self.assertFalse(self.paths['orphan'].parent.exists()); self.assertFalse(orphan.exists())
        self.assertTrue(all((self.root / row['storagePath']).exists() for row in manifest['videoEntries']))

    def test_video_audit_rejects_cross_scope_duplicate_caption_only_format_and_symlink_boundaries(self):
        manifest = self.video_manifest()
        for changes in ({'projectId': 'foreign'}, {'format': 'video/webm'}, {'fileName': '../unsafe.mp4'},
                        {'durationMs': 0}, {'storagePath': 'projects/project/videos/video/../video/content'}):
            broken = json.loads(json.dumps(manifest)); broken['videoEntries'][0].update(changes)
            self.assertEqual(2, self.run_audit(broken, repair=True).returncode)
        broken = dict(manifest, videoEntries=[manifest['videoEntries'][1]])
        self.assertEqual(2, self.run_audit(broken, repair=True).returncode)
        broken = dict(manifest, videoEntries=manifest['videoEntries'] + [manifest['videoEntries'][0]])
        self.assertEqual(2, self.run_audit(broken, repair=True).returncode)
        path = self.root / manifest['videoEntries'][1]['storagePath']; path.unlink(); path.symlink_to(self.paths['r1'] / 'index.html')
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(self.paths['orphan'].parent.exists())

    def test_token_package_repair_requires_complete_graph_and_preserves_original_bytes(self):
        directory = self.root / 'projects/project/design-token-packages/package'
        directory.mkdir(parents=True)
        payload = b'\xef\xbb\xbf{ "accent": { "$type": "number", "$value": 3 } }\r\n'
        (directory / 'content').write_bytes(payload)
        old = dict(self.complete(self.entries(('r1', 'r2'))), formatVersion=4,
                   sourceSchema='immutable-revisions-materials-v1',
                   materialReferencesChecked=True, materialEntries=[])
        self.assertEqual(2, self.run_audit(old, repair=True).returncode)
        self.assertTrue(self.paths['orphan'].parent.exists())
        manifest = dict(old, formatVersion=5, sourceSchema='immutable-revisions-token-packages-v1',
                        tokenPackageReferencesChecked=True, tokenPackageEntries=[{
                            'projectId': 'project', 'versionId': 'version', 'revisionId': 'r1',
                            'packageId': 'package', 'storagePath': str((directory / 'content').relative_to(self.root)),
                            'size': len(payload), 'sha256': hashlib.sha256(payload).hexdigest()}])
        (directory / 'content').write_bytes(payload.replace(b'3', b'4'))
        self.assertEqual(1, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(self.paths['orphan'].parent.exists())
        (directory / 'content').write_bytes(payload)
        self.assertEqual(0, self.run_audit(manifest, repair=True).returncode)
        self.assertEqual(payload, (directory / 'content').read_bytes())
        self.assertFalse(self.paths['orphan'].parent.exists())
        self.paths['orphan'].mkdir(parents=True)
        research = dict(manifest, formatVersion=6, sourceSchema='immutable-revisions-usability-v1',
                        usabilityReferencesChecked=True, tokenPackageReferencesChecked=False)
        self.assertEqual(2, self.run_audit(research, repair=True).returncode)
        self.assertTrue(self.paths['orphan'].exists())
        research['tokenPackageReferencesChecked'] = True
        self.assertEqual(0, self.run_audit(research, repair=True).returncode)
        self.assertEqual(payload, (directory / 'content').read_bytes())
        self.assertFalse(self.paths['orphan'].parent.exists())

    def test_usability_metadata_requires_checked_complete_graph_before_any_repair(self):
        manifest = dict(self.complete(self.entries(('r1', 'r2'))), formatVersion=6,
                        sourceSchema='immutable-revisions-usability-v1', materialReferencesChecked=True,
                        materialEntries=[], tokenPackageReferencesChecked=False, tokenPackageEntries=[],
                        usabilityReferencesChecked=True)
        for change in ({'usabilityReferencesChecked': False}, {'referencesComplete': False},
                       {'integrityErrors': 1}, {'sourceSchema': 'immutable-revisions-token-packages-v1'}):
            result = self.run_audit(dict(manifest, **change), repair=True)
            self.assertEqual(2, result.returncode)
            self.assertTrue(self.paths['orphan'].parent.exists())
        result = self.run_audit(manifest, repair=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertFalse(self.paths['orphan'].parent.exists())
        self.assertTrue(self.paths['r1'].exists())
        self.assertNotIn('taskAnswers', result.stdout)
        self.assertNotIn('feedback', result.stdout)

    def test_token_package_manifest_rejects_cross_root_paths_and_duplicate_payloads(self):
        directory = self.root / 'projects/project/design-token-packages/package'
        directory.mkdir(parents=True)
        (directory / 'content').write_bytes(b'{}')
        entry = {'projectId': 'project', 'versionId': 'version', 'revisionId': 'r1', 'packageId': 'package',
                 'storagePath': str((directory / 'content').relative_to(self.root)),
                 'size': 2, 'sha256': hashlib.sha256(b'{}').hexdigest()}
        manifest = dict(self.complete(self.entries(('r1', 'r2'))), formatVersion=5,
                        sourceSchema='immutable-revisions-token-packages-v1', materialReferencesChecked=True,
                        materialEntries=[], tokenPackageReferencesChecked=True, tokenPackageEntries=[entry])
        for change in ({'storagePath': 'projects/other/design-token-packages/package/content'},
                       {'size': True}, {'sha256': 'invalid'}):
            manifest['tokenPackageEntries'] = [dict(entry, **change)]
            self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
            self.assertTrue(self.paths['orphan'].parent.exists())
        manifest['tokenPackageEntries'] = [entry, dict(entry, packageId='other')]
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)

    def test_legacy_current_only_manifest_is_read_only(self):
        entries = self.entries(('r2',))
        self.assertEqual(0, self.run_audit(entries).returncode)
        result = self.run_audit(entries, repair=True)
        self.assertEqual(2, result.returncode)
        self.assertIn('complete revision reference export', result.stderr)
        self.assertTrue(all(path.exists() for path in self.paths.values()))

    def test_complete_export_retains_history_and_only_reclaims_unreferenced_directory(self):
        result = self.run_audit(self.complete(self.entries(('r1', 'r2'))), repair=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(self.paths['r1'].exists())
        self.assertTrue(self.paths['r2'].exists())
        self.assertFalse(self.paths['orphan'].parent.exists())

    def test_invalid_reference_never_starts_repair(self):
        entries = self.entries(('r1',))
        entries.append({'id': 'bad', 'projectId': 'project', 'storagePath': '../outside'})
        result = self.run_audit(self.complete(entries), repair=True)
        self.assertEqual(2, result.returncode)
        self.assertTrue(all(path.exists() for path in self.paths.values()))

    def test_missing_revision_schema_or_broken_associations_cannot_authorize_repair(self):
        manifest = self.complete(self.entries(('r2',)))
        variants = [dict(manifest, sourceSchema='legacy-current-only'),
                    dict(manifest, integrityErrors=1),
                    {key: value for key, value in manifest.items() if key != 'integrityErrors'}]
        for candidate in variants:
            with self.subTest(candidate=candidate):
                self.assertEqual(2, self.run_audit(candidate, repair=True).returncode)
                self.assertTrue(all(path.exists() for path in self.paths.values()))

    def test_deleted_revision_entries_remain_referenced(self):
        entries = self.entries(('r1', 'r2'))
        entries[0].update(deletedTime=1720000000000, revisionId='retained-history')
        result = self.run_audit(self.complete(entries), repair=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(self.paths['r1'].exists())
        self.assertTrue(self.paths['r2'].exists())

    def test_legacy_path_alias_never_authorizes_offline_repair(self):
        entries = self.entries(('r1', 'r2'))
        entries[0]['storagePath'] = 'projects/project/versions/alias/../r1/site'
        result = self.run_audit(self.complete(entries), repair=True)
        self.assertEqual(2, result.returncode)
        self.assertIn('Invalid storage boundary', result.stderr)
        self.assertTrue(all(path.exists() for path in self.paths.values()))

    def test_unchecked_receipt_export_is_diagnostic_only(self):
        manifest = self.complete(self.entries(('r1', 'r2')))
        manifest.pop('receiptReferencesChecked')
        self.assertEqual(0, self.run_audit(manifest).returncode)
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(self.paths['orphan'].exists())

    def test_database_integrity_error_fails_even_when_all_references_exist(self):
        manifest = self.complete(self.entries(('r1', 'r2', 'orphan')), errors=1)
        result = self.run_audit(manifest)
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertEqual([{'kind': 'database-integrity', 'count': 1}], json.loads(result.stdout))
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(all(path.exists() for path in self.paths.values()))

    def test_missing_reference_fails_read_and_never_repairs_other_directories(self):
        manifest = self.complete(self.entries(('r1', 'r2')))
        self.paths['r1'].rename(self.paths['r1'].with_name('missing-site'))
        for repair in (False, True):
            with self.subTest(repair=repair):
                result = self.run_audit(manifest, repair=repair)
                self.assertEqual(1, result.returncode, result.stderr)
                self.assertIn('missing-files', result.stdout)
                self.assertTrue(self.paths['orphan'].exists())

    def test_nested_symlink_fails_read_and_never_repairs_other_directories(self):
        outside = Path(self.workspace.name) / 'outside'
        outside.write_text('unrelated')
        (self.paths['r1'] / 'linked-asset').symlink_to(outside)
        manifest = self.complete(self.entries(('r1', 'r2')))
        for repair in (False, True):
            with self.subTest(repair=repair):
                result = self.run_audit(manifest, repair=repair)
                self.assertEqual(1, result.returncode, result.stderr)
                self.assertIn('symlink', result.stdout)
                self.assertTrue(self.paths['orphan'].exists())
        self.assertEqual('unrelated', outside.read_text())


    def image(self, attempt='a' * 43, message='message', content=b'private image'):
        path = self.root / 'projects/project/review-images' / attempt / 'image'
        path.parent.mkdir(parents=True)
        path.write_bytes(content)
        return path, {'projectId': 'project', 'versionId': 'logical-version', 'messageId': message,
                      'storagePath': path.relative_to(self.root).as_posix(), 'size': len(content),
                      'sha256': hashlib.sha256(content).hexdigest()}

    def test_v3_keeps_public_internal_and_soft_deleted_images_and_only_removes_orphans(self):
        image, row = self.image()
        internal, internal_row = self.image('b' * 43, 'internal-message', b'internal')
        orphan, _ = self.image('c' * 43, 'unused')
        manifest = self.complete(self.entries(('r1', 'r2')))
        manifest['imageEntries'] = [dict(row, deletedTime=1), internal_row]
        result = self.run_audit(manifest, repair=True)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(b'private image', image.read_bytes())
        self.assertEqual(b'internal', internal.read_bytes())
        self.assertFalse(orphan.parent.exists())
        self.assertFalse(self.paths['orphan'].parent.exists())

    def test_legacy_v2_never_repairs_and_labels_images_unchecked(self):
        image, _ = self.image()
        manifest = dict(self.complete(self.entries(('r1', 'r2'))), formatVersion=2,
                        sourceSchema='immutable-revisions-v1')
        manifest.pop('imageReferencesChecked')
        manifest.pop('imageEntries')
        result = self.run_audit(manifest)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn('unchecked-image-directory', result.stdout)
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(image.exists())
        self.assertTrue(self.paths['orphan'].exists())

    def test_every_bad_image_reference_prevents_any_version_or_image_repair(self):
        image, row = self.image()
        orphan, _ = self.image('b' * 43, 'unused')
        manifest = self.complete(self.entries(('r1', 'r2')))
        variants = [dict(row, storagePath='../outside'), dict(row, size=True), dict(row, size=0),
                    dict(row, sha256='invalid'), dict(row, messageId='bad/id'),
                    dict(row, storagePath=row['storagePath'].replace('project/', 'other/'))]
        for invalid in variants:
            with self.subTest(invalid=invalid):
                manifest['imageEntries'] = [invalid]
                self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
                self.assertTrue(image.exists())
                self.assertTrue(orphan.exists())
                self.assertTrue(self.paths['orphan'].exists())
        manifest['imageEntries'] = [row, dict(row, messageId='another')]
        self.assertEqual(2, self.run_audit(manifest, repair=True).returncode)
        self.assertTrue(orphan.exists())

    def test_missing_size_corrupt_or_symlink_image_prevents_all_repair(self):
        image, row = self.image()
        orphan, _ = self.image('b' * 43, 'unused')
        manifest = self.complete(self.entries(('r1', 'r2')))
        manifest['imageEntries'] = [row]
        outside = Path(self.workspace.name) / 'private-outside'
        outside.write_bytes(b'private image')
        for fault in ('missing', 'size', 'hash', 'symlink'):
            with self.subTest(fault=fault):
                image.unlink(missing_ok=True)
                if fault == 'size':
                    image.write_bytes(b'short')
                elif fault == 'hash':
                    image.write_bytes(b'PRIVATE IMAGE')
                elif fault == 'symlink':
                    image.symlink_to(outside)
                for repair in (False, True):
                    result = self.run_audit(manifest, repair=repair)
                    self.assertNotEqual(0, result.returncode)
                    self.assertTrue(orphan.exists())
                    self.assertTrue(self.paths['orphan'].exists())
        self.assertEqual(b'private image', outside.read_bytes())

    def test_unchecked_or_omitted_image_references_do_not_authorize_repair(self):
        _, row = self.image()
        manifest = self.complete(self.entries(('r1', 'r2')))
        manifest['imageEntries'] = [row]
        for key in ('imageReferencesChecked', 'imageEntries'):
            with self.subTest(key=key):
                invalid = dict(manifest)
                invalid.pop(key)
                self.assertEqual(2, self.run_audit(invalid, repair=True).returncode)
                self.assertTrue(self.paths['orphan'].exists())

    def test_unexpected_image_directory_and_nested_symlink_block_all_repair(self):
        image, row = self.image()
        manifest = self.complete(self.entries(('r1', 'r2')))
        manifest['imageEntries'] = [row]
        unexpected = image.parent.parent / 'not-an-owned-attempt'
        unexpected.mkdir()
        result = self.run_audit(manifest, repair=True)
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertTrue(self.paths['orphan'].exists())
        unexpected.rmdir()
        outside = Path(self.workspace.name) / 'outside'
        outside.write_text('retained')
        (image.parent / 'unexpected-link').symlink_to(outside)
        result = self.run_audit(manifest, repair=True)
        self.assertEqual(1, result.returncode, result.stderr)
        self.assertTrue(self.paths['orphan'].exists())


if __name__ == '__main__':
    unittest.main()
