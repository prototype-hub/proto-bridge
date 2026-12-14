#!/usr/bin/env python3
"""Audit a quiescent snapshot against retained revision and private review-image references."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil


def video_format_matches(path):
    """Walk bounded top-level BMFF boxes; upload-time codec validation remains authoritative."""
    size, offset, count, types, brands = path.stat().st_size, 0, 0, set(), False
    with path.open('rb') as stream:
        while offset < size:
            stream.seek(offset)
            header = stream.read(16)
            if len(header) < 8:
                return False
            length, kind = int.from_bytes(header[:4], 'big'), header[4:8]
            header_size = 8
            if length == 1:
                if len(header) != 16:
                    return False
                length, header_size = int.from_bytes(header[8:], 'big'), 16
            elif length == 0:
                length = size - offset
            count += 1
            if length < header_size or length > size - offset or count > 100000 or kind == b'moof':
                return False
            types.add(kind)
            if kind == b'ftyp':
                payload_size = length - header_size
                if payload_size < 8 or payload_size % 4:
                    return False
                stream.seek(offset + header_size)
                major = stream.read(4); stream.read(4)
                allowed = {b'isom', b'iso2', b'iso3', b'iso4', b'iso5', b'iso6', b'mp41', b'mp42', b'avc1'}
                brands = major in allowed
                for _ in range((payload_size - 8) // 4):
                    brands = stream.read(4) in allowed or brands
            offset += length
    return brands and {b'ftyp', b'moov', b'mdat'} <= types


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', required=True)
    parser.add_argument('--manifest', required=True)
    parser.add_argument('--delete-unreferenced', action='store_true')
    parser.add_argument('--offline', action='store_true')
    parser.add_argument('--confirm')
    args = parser.parse_args()
    root = Path(args.root).absolute()
    if root.is_symlink():
        parser.error('Storage root must not be a symlink')
    root = root.resolve()
    if not root.is_dir():
        parser.error('Storage root must be an existing directory')
    manifest = json.loads(Path(args.manifest).read_text())
    complete = (isinstance(manifest, dict)
                and manifest.get('format') == 'prototype-hub-storage-references'
                and ((manifest.get('formatVersion') == 3 and manifest.get('sourceSchema') == 'immutable-revisions-review-images-v1')
                     or (manifest.get('formatVersion') == 4 and manifest.get('sourceSchema') == 'immutable-revisions-materials-v1'
                         and manifest.get('materialReferencesChecked') is True)
                     or (manifest.get('formatVersion') == 5 and manifest.get('sourceSchema') == 'immutable-revisions-token-packages-v1'
                         and manifest.get('materialReferencesChecked') is True
                         and manifest.get('tokenPackageReferencesChecked') is True)
                     or (manifest.get('formatVersion') == 6 and manifest.get('sourceSchema') == 'immutable-revisions-usability-v1'
                         and manifest.get('materialReferencesChecked') is True
                         and manifest.get('usabilityReferencesChecked') is True)
                     or (manifest.get('formatVersion') == 7 and manifest.get('sourceSchema') == 'immutable-revisions-videos-v1'
                         and manifest.get('materialReferencesChecked') is True
                         and manifest.get('tokenPackageReferencesChecked') is True
                         and manifest.get('usabilityReferencesChecked') is True
                         and manifest.get('videoReferencesChecked') is True)
                     or (manifest.get('formatVersion') == 8 and manifest.get('sourceSchema') == 'immutable-revisions-project-covers-v1'
                         and manifest.get('materialReferencesChecked') is True))
                and manifest.get('imageReferencesChecked') is True
                and manifest.get('coverReferencesChecked') is True
                and manifest.get('referencesComplete') is True
                and manifest.get('receiptReferencesChecked') is True
                and type(manifest.get('integrityErrors')) is int
                and manifest.get('integrityErrors') == 0)
    rows = manifest.get('entries') if isinstance(manifest, dict) else manifest
    if not isinstance(rows, list):
        parser.error('Storage reference entries must be an array')
    image_rows = manifest.get('imageEntries', []) if isinstance(manifest, dict) else []
    if not isinstance(image_rows, list):
        parser.error('Image reference entries must be an array')
    if isinstance(manifest, dict) and manifest.get('formatVersion') in (3, 4, 5, 6, 7, 8) and 'imageEntries' not in manifest:
        parser.error('Formats 3-8 require imageEntries')
    images_checked = (isinstance(manifest, dict) and manifest.get('formatVersion') in (3, 4, 5, 6, 7, 8)
                      and manifest.get('imageReferencesChecked') is True
                      and manifest.get('coverReferencesChecked') is True)
    cover_rows = manifest.get('coverEntries', []) if isinstance(manifest, dict) else []
    if not isinstance(cover_rows, list):
        parser.error('Project cover reference entries must be an array')
    if isinstance(manifest, dict) and manifest.get('coverReferencesChecked') is True and 'coverEntries' not in manifest:
        parser.error('Checked project covers require reference entries')
    material_rows = manifest.get('materialEntries', []) if isinstance(manifest, dict) else []
    materials_checked = (isinstance(manifest, dict) and manifest.get('formatVersion') in (4, 5, 6, 7, 8)
                         and manifest.get('materialReferencesChecked') is True)
    if not isinstance(material_rows, list):
        parser.error('Material reference entries must be an array')
    if isinstance(manifest, dict) and manifest.get('formatVersion') in (4, 5, 6, 7, 8) and 'materialEntries' not in manifest:
        parser.error('Formats 4-8 require materialEntries')
    if args.delete_unreferenced and not materials_checked and any((root / 'projects').glob('*/materials/*')):
        parser.error('Private material directories require materialReferencesChecked=true in a complete export (formats 4-8)')
    token_rows = manifest.get('tokenPackageEntries', []) if isinstance(manifest, dict) else []
    tokens_checked = (isinstance(manifest, dict) and manifest.get('formatVersion') in (5, 6, 7, 8)
                      and manifest.get('tokenPackageReferencesChecked') is True)
    if not isinstance(token_rows, list):
        parser.error('Token package entries must be an array')
    if isinstance(manifest, dict) and manifest.get('formatVersion') in (5, 6, 7, 8) and 'tokenPackageEntries' not in manifest:
        parser.error('Formats 5-8 require tokenPackageEntries')
    if args.delete_unreferenced and not tokens_checked and any((root / 'projects').glob('*/design-token-packages/*')):
        parser.error('Token package directories require tokenPackageReferencesChecked=true in a complete export (formats 5-8)')
    video_rows = manifest.get('videoEntries', []) if isinstance(manifest, dict) else []
    videos_checked = (isinstance(manifest, dict) and manifest.get('formatVersion') in (7, 8)
                      and manifest.get('videoReferencesChecked') is True)
    if not isinstance(video_rows, list):
        parser.error('Video file entries must be an array')
    if isinstance(manifest, dict) and manifest.get('formatVersion') in (7, 8) and 'videoEntries' not in manifest:
        parser.error('Formats 7-8 require videoEntries for videos and captions')
    if args.delete_unreferenced and not videos_checked and any((root / 'projects').glob('*/videos/*')):
        parser.error('Video file directories require videoReferencesChecked=true in a complete export (formats 7-8)')
    if args.delete_unreferenced:
        # Legacy exports cannot prove that a private image directory is unreferenced.
        if not complete:
            parser.error('Repair requires a complete revision reference export matching the database schema, '
                         'including receiptReferencesChecked, imageReferencesChecked and coverReferencesChecked. '
                         'Re-export with tools/export-storage-manifest.sql')
        if not args.offline or not args.confirm or Path(args.confirm).resolve() != root:
            parser.error('Repair requires --offline and --confirm equal to the absolute storage root')
    referenced = set()
    findings = []
    if (isinstance(manifest, dict) and type(manifest.get('integrityErrors')) is int
            and manifest['integrityErrors'] != 0):
        findings.append({'kind': 'database-integrity', 'count': manifest['integrityErrors']})
    for path in sorted(root.rglob('*')):
        if path.is_symlink():
            findings.append({'kind': 'symlink', 'path': str(path.relative_to(root))})
    for row in rows:
        if not isinstance(row, dict):
            parser.error('Invalid storage reference entry')
        project, storage = row.get('projectId'), row.get('storagePath')
        if not isinstance(project, str) or not re.fullmatch('[A-Za-z0-9_-]{1,128}', project):
            parser.error('Invalid project in manifest')
        if not isinstance(storage, str) or not re.fullmatch(
                r'projects/' + re.escape(project) + r'/versions/[A-Za-z0-9_-]{1,128}/site', storage):
            parser.error('Invalid storage boundary in manifest')
        path = root / storage
        version = path.parent
        if (not path.is_relative_to(root)
                or version.parent != root / 'projects' / project / 'versions'):
            parser.error('Invalid storage boundary in manifest')
        if any(part.is_symlink() for part in
               (path, version, version.parent, version.parent.parent)):
            parser.error('Symlink in manifest storage boundary')
        referenced.add(version)
        if not path.is_dir():
            findings.append({'kind': 'missing-files', 'projectId': project,
                             'versionId': row.get('id')})
    referenced_images = set()
    image_messages = set()
    for row in image_rows:
        if not isinstance(row, dict):
            parser.error('Invalid image reference entry')
        project, version, message, storage = (row.get(key) for key in
                                             ('projectId', 'versionId', 'messageId', 'storagePath'))
        if any(not isinstance(value, str) or not re.fullmatch('[A-Za-z0-9_-]{1,128}', value)
               for value in (project, version, message)):
            parser.error('Invalid image resource identity')
        if not isinstance(storage, str) or not re.fullmatch(
                r'projects/' + re.escape(project) + r'/review-images/[A-Za-z0-9_-]{43}/image', storage):
            parser.error('Invalid image storage boundary in manifest')
        size, digest = row.get('size'), row.get('sha256')
        if (type(size) is not int or not 0 < size <= 5 * 1024 * 1024 or
                not isinstance(digest, str) or not re.fullmatch('[0-9a-f]{64}', digest)):
            parser.error('Invalid image size or checksum in manifest')
        path = root / storage
        if path.parent in referenced_images or message in image_messages:
            parser.error('Duplicate image reference in manifest')
        referenced_images.add(path.parent)
        image_messages.add(message)
        if any(part.is_symlink() for part in
               (path, path.parent, path.parent.parent, path.parent.parent.parent)):
            parser.error('Symlink in manifest image boundary')
        identity = {'projectId': project, 'versionId': version, 'messageId': message}
        if not path.is_file():
            findings.append(dict(kind='missing-image', **identity))
        elif path.stat().st_size != size:
            findings.append(dict(kind='image-size-mismatch', **identity))
        else:
            checksum = hashlib.sha256()
            with path.open('rb') as stream:
                for block in iter(lambda: stream.read(1024 * 1024), b''):
                    checksum.update(block)
            if checksum.hexdigest() != digest:
                findings.append(dict(kind='image-hash-mismatch', **identity))
    # Project covers share the private image uploader; include soft-deleted project roots.
    for row in cover_rows:
        if not isinstance(row, dict):
            parser.error('Invalid project cover reference')
        project, storage = row.get('projectId'), row.get('storagePath')
        if (not isinstance(project, str) or not re.fullmatch('[A-Za-z0-9_-]{1,128}', project)
                or not isinstance(storage, str) or not re.fullmatch(
                    r'projects/' + re.escape(project) + r'/review-images/[A-Za-z0-9_-]{43}/image', storage)):
            parser.error('Invalid project cover storage boundary')
        path = root / storage
        if path.parent in referenced_images:
            parser.error('Duplicate private image reference in manifest')
        referenced_images.add(path.parent)
        if any(part.is_symlink() for part in (path, path.parent, path.parent.parent, path.parent.parent.parent)):
            parser.error('Symlink in project cover boundary')
        if not path.is_file():
            findings.append({'kind': 'missing-project-cover', 'projectId': project})
        elif not 0 < path.stat().st_size <= 5 * 1024 * 1024:
            findings.append({'kind': 'invalid-project-cover-size', 'projectId': project})
    referenced_materials = set()
    material_ids = set()
    prototype_revisions = set()
    for row in material_rows:
        if not isinstance(row, dict):
            parser.error('Invalid material reference entry')
        project, version, revision, material, kind, storage = (row.get(key) for key in
            ('projectId', 'versionId', 'revisionId', 'materialId', 'materialType', 'storagePath'))
        if any(not isinstance(value, str) or not re.fullmatch('[A-Za-z0-9_-]{1,128}', value)
               for value in (project, version, revision, material)) or material in material_ids:
            parser.error('Invalid or duplicate material identity')
        material_ids.add(material)
        size, digest = row.get('size'), row.get('sha256')
        if (kind not in ('prototype', 'image', 'document') or type(size) is not int or size < 1
                or (kind != 'prototype' and size > 20 * 1024 * 1024)
                or not isinstance(digest, str) or not re.fullmatch('[a-f0-9]{64}', digest)):
            parser.error('Invalid material size or checksum')
        pattern = (r'projects/' + re.escape(project) + r'/versions/[A-Za-z0-9_-]{1,128}/original\.zip'
                   if kind == 'prototype' else
                   r'projects/' + re.escape(project) + r'/materials/[A-Za-z0-9_-]{1,128}/content')
        if not isinstance(storage, str) or not re.fullmatch(pattern, storage):
            parser.error('Invalid material storage boundary')
        path = root / storage
        if any(part.is_symlink() for part in (path, path.parent, path.parent.parent, path.parent.parent.parent)):
            parser.error('Symlink in material storage boundary')
        if kind == 'prototype':
            if revision in prototype_revisions or path.parent not in referenced:
                parser.error('Invalid prototype source association')
            prototype_revisions.add(revision)
        else:
            if path.parent in referenced_materials:
                parser.error('Duplicate material payload reference')
            referenced_materials.add(path.parent)
        identity = {'projectId': project, 'versionId': version, 'revisionId': revision, 'materialId': material}
        if not path.is_file():
            findings.append(dict(kind='missing-material', **identity))
        elif path.stat().st_size != size:
            findings.append(dict(kind='material-size-mismatch', **identity))
        else:
            checksum = hashlib.sha256()
            with path.open('rb') as stream:
                for block in iter(lambda: stream.read(1024 * 1024), b''):
                    checksum.update(block)
            if checksum.hexdigest() != digest:
                findings.append(dict(kind='material-hash-mismatch', **identity))
    referenced_tokens = set()
    token_ids = set()
    for row in token_rows:
        if not isinstance(row, dict):
            parser.error('Invalid token package reference entry')
        project, version, revision, package, storage = (row.get(key) for key in
            ('projectId', 'versionId', 'revisionId', 'packageId', 'storagePath'))
        if any(not isinstance(value, str) or not re.fullmatch('[A-Za-z0-9_-]{1,128}', value)
               for value in (project, version, revision, package)) or package in token_ids:
            parser.error('Invalid or duplicate token package identity')
        token_ids.add(package)
        size, digest = row.get('size'), row.get('sha256')
        if (type(size) is not int or not 1 <= size <= 1048576 or not isinstance(digest, str)
                or not re.fullmatch('[a-f0-9]{64}', digest)):
            parser.error('Invalid token package size or checksum')
        if (not isinstance(storage, str) or not re.fullmatch(
                r'projects/' + re.escape(project) + r'/design-token-packages/[A-Za-z0-9_-]{1,128}/content', storage)):
            parser.error('Invalid token package storage boundary')
        path = root / storage
        if any(part.is_symlink() for part in (path, path.parent, path.parent.parent, path.parent.parent.parent)):
            parser.error('Symlink in token package storage boundary')
        if path.parent in referenced_tokens:
            parser.error('Duplicate token package payload reference')
        referenced_tokens.add(path.parent)
        identity = {'projectId': project, 'versionId': version, 'revisionId': revision, 'packageId': package}
        if not path.is_file():
            findings.append(dict(kind='missing-token-package', **identity))
        elif path.stat().st_size != size:
            findings.append(dict(kind='token-package-size-mismatch', **identity))
        elif hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            findings.append(dict(kind='token-package-hash-mismatch', **identity))
    referenced_videos = set()
    video_ids = set()
    media_ids = {}
    for row in video_rows:
        if not isinstance(row, dict):
            parser.error('Invalid video file reference entry')
        project, version, revision, video, kind, storage = (row.get(key) for key in
            ('projectId', 'versionId', 'revisionId', 'videoId', 'kind', 'storagePath'))
        if any(not isinstance(value, str) or not re.fullmatch('[A-Za-z0-9_-]{1,128}', value)
               for value in (project, version, revision, video)) or (video, kind) in video_ids:
            parser.error('Invalid or duplicate video file identity')
        video_ids.add((video, kind))
        if kind == 'video':
            media_ids[(project, version, revision, video)] = row.get('durationMs')
        size, digest, format_name, file_name, duration = (row.get(key) for key in
            ('size', 'sha256', 'format', 'fileName', 'durationMs'))
        if (kind not in ('video', 'caption') or type(size) is not int
                or not 1 <= size <= (104857600 if kind == 'video' else 1048576)
                or not isinstance(digest, str) or not re.fullmatch('[a-f0-9]{64}', digest)
                or format_name != ('video/mp4' if kind == 'video' else 'text/vtt')
                or type(duration) is not int or not 1 <= duration <= 86400000
                or not isinstance(file_name, str) or not 1 <= len(file_name) <= 255
                or re.search(r'[\x00-\x1f\x7f/\\]', file_name)
                or not file_name.lower().endswith('.mp4' if kind == 'video' else '.vtt')):
            parser.error('Invalid video file size, checksum or format')
        if not isinstance(storage, str) or not re.fullmatch(
                r'projects/' + re.escape(project) + r'/videos/[A-Za-z0-9_-]{1,128}/content', storage):
            parser.error('Invalid video file storage boundary')
        path = root / storage
        if any(part.is_symlink() for part in (path, path.parent, path.parent.parent, path.parent.parent.parent)):
            parser.error('Symlink in video file storage boundary')
        if path.parent in referenced_videos:
            parser.error('Duplicate video or caption payload reference')
        referenced_videos.add(path.parent)
        identity = {'projectId': project, 'versionId': version, 'revisionId': revision, 'videoId': video, 'fileKind': kind}
        if not path.is_file():
            findings.append(dict(kind='missing-video-file', **identity))
        elif path.stat().st_size != size:
            findings.append(dict(kind='video-file-size-mismatch', **identity))
        else:
            checksum = hashlib.sha256()
            with path.open('rb') as stream:
                header = stream.read(16)
                checksum.update(header)
                for block in iter(lambda: stream.read(1024 * 1024), b''):
                    checksum.update(block)
            if checksum.hexdigest() != digest:
                findings.append(dict(kind='video-file-hash-mismatch', **identity))
            elif ((kind == 'video' and not video_format_matches(path))
                    or (kind == 'caption' and not header.removeprefix(b'\xef\xbb\xbf').startswith((b'WEBVTT\n', b'WEBVTT\r\n', b'WEBVTT\r')))):
                findings.append(dict(kind='video-file-format-mismatch', **identity))
    if any(media_ids.get((row['projectId'], row['versionId'], row['revisionId'], row['videoId'])) != row['durationMs']
           for row in video_rows if row['kind'] == 'caption'):
        parser.error('Caption file has no matching video reference')
    unreferenced = []
    for version in sorted((root / 'projects').glob('*/versions/*')):
        if any(part.is_symlink() for part in
               (version, version.parent, version.parent.parent, version.parent.parent.parent)):
            findings.append({'kind': 'symlink', 'path': str(version.relative_to(root))})
            continue
        if version not in referenced and version.is_dir():
            unreferenced.append(version)
            findings.append({'kind': 'unreferenced-directory',
                             'path': str(version.relative_to(root))})
    for image in sorted((root / 'projects').glob('*/review-images/*')):
        if any(part.is_symlink() for part in
               (image, image.parent, image.parent.parent, image.parent.parent.parent)):
            findings.append({'kind': 'symlink', 'path': str(image.relative_to(root))})
            continue
        if (not image.is_dir() or not re.fullmatch('[A-Za-z0-9_-]{43}', image.name) or
                not re.fullmatch('[A-Za-z0-9_-]{1,128}', image.parent.parent.name)):
            findings.append({'kind': 'invalid-image-directory', 'path': str(image.relative_to(root))})
        elif image not in referenced_images:
            if images_checked:
                unreferenced.append(image)
            findings.append({'kind': 'unreferenced-directory' if images_checked else 'unchecked-image-directory',
                             'path': str(image.relative_to(root))})
    for material in sorted((root / 'projects').glob('*/materials/*')):
        if any(part.is_symlink() for part in (material, material.parent, material.parent.parent, material.parent.parent.parent)):
            findings.append({'kind': 'symlink', 'path': str(material.relative_to(root))})
            continue
        if not material.is_dir() or not re.fullmatch('[A-Za-z0-9_-]{1,128}', material.name):
            findings.append({'kind': 'invalid-material-directory', 'path': str(material.relative_to(root))})
        elif material not in referenced_materials:
            if materials_checked:
                unreferenced.append(material)
            findings.append({'kind': 'unreferenced-directory' if materials_checked else 'unchecked-material-directory',
                             'path': str(material.relative_to(root))})
    for package in sorted((root / 'projects').glob('*/design-token-packages/*')):
        if any(part.is_symlink() for part in (package, package.parent, package.parent.parent, package.parent.parent.parent)):
            findings.append({'kind': 'symlink', 'path': str(package.relative_to(root))})
            continue
        if not package.is_dir() or not re.fullmatch('[A-Za-z0-9_-]{1,128}', package.name):
            findings.append({'kind': 'invalid-token-package-directory', 'path': str(package.relative_to(root))})
        elif package not in referenced_tokens:
            if tokens_checked:
                unreferenced.append(package)
            findings.append({'kind': 'unreferenced-directory' if tokens_checked else 'unchecked-token-package-directory',
                             'path': str(package.relative_to(root))})
    for video in sorted((root / 'projects').glob('*/videos/*')):
        if any(part.is_symlink() for part in (video, video.parent, video.parent.parent, video.parent.parent.parent)):
            findings.append({'kind': 'symlink', 'path': str(video.relative_to(root))})
            continue
        if not video.is_dir() or not re.fullmatch('[A-Za-z0-9_-]{1,128}', video.name):
            findings.append({'kind': 'invalid-video-directory', 'path': str(video.relative_to(root))})
        elif video not in referenced_videos:
            if videos_checked:
                unreferenced.append(video)
            findings.append({'kind': 'unreferenced-directory' if videos_checked else 'unchecked-video-directory',
                             'path': str(video.relative_to(root))})
    print(json.dumps(findings, ensure_ascii=False, indent=2))
    # A broken snapshot cannot authorize any repair, even of an apparently orphaned
    # directory. Scan every reference first so failure never leaves partial repair.
    if any(finding['kind'] not in ('unreferenced-directory', 'unchecked-image-directory', 'unchecked-material-directory', 'unchecked-token-package-directory', 'unchecked-video-directory')
           for finding in findings):
        return 1
    if args.delete_unreferenced:
        for version in unreferenced:
            if any(part.is_symlink() for part in
                   (version, version.parent, version.parent.parent, version.parent.parent.parent)):
                parser.error('Refusing repair through symlink')
            shutil.rmtree(version)
        print('Removed ' + str(len(unreferenced)) + ' unreferenced directories from the offline snapshot')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
