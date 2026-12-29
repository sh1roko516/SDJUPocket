"""Read a reviewed adapter source release into memory. Nothing is extracted or executed."""
import io
import json
import re
import stat
from pathlib import Path
from zipfile import BadZipFile, ZIP_STORED, ZipFile

import sync


LIMIT = 8 * 1024 * 1024


def _distinct(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("发行清单存在重复字段 " + key)
        result[key] = value
    return result


def read_archive(path, expected_sha, expected_files):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", expected_sha):
        raise ValueError("请提供来自可信来源的源码包 SHA-256")
    with Path(path).open("rb") as stream:
        data = stream.read(LIMIT + 1)
    # Verify and parse the exact same bytes. The manifest inside cannot vouch for the archive.
    if len(data) > LIMIT or sync.digest(data) != expected_sha.lower():
        raise ValueError("学校适配器源码包过大或 SHA-256 不符")
    try:
        with ZipFile(io.BytesIO(data)) as archive:
            entries = archive.infolist()
            names = {item.filename for item in entries}
            if names != expected_files | {"manifest.json"} or len(entries) != len(names):
                raise ValueError("源码包文件重复或与宿主认可的清单不符")
            if sum(i.file_size for i in entries) > LIMIT:
                raise ValueError("源码包内容过大")
            files = {}
            for item in entries:
                if (item.filename != item.orig_filename or item.compress_type != ZIP_STORED
                        or item.compress_size != item.file_size or item.flag_bits & 1
                        or stat.S_IFMT(item.external_attr >> 16) not in (0, stat.S_IFREG)):
                    raise ValueError("只接受未压缩的普通源码文件")
                files[item.filename] = archive.read(item)
    except (BadZipFile, NotImplementedError, EOFError) as error:
        raise ValueError("无法读取学校适配器源码包") from error

    try:
        manifest = json.loads(files.pop("manifest.json").decode("utf-8"), object_pairs_hook=_distinct)
    except RecursionError as error:
        raise ValueError("发行清单嵌套过深") from error
    if not isinstance(manifest, dict) or type(manifest.get("schema")) is not int or manifest["schema"] != 1:
        raise ValueError("不支持此发行清单版本")
    if manifest.get("sha256") != {key: sync.digest(raw) for key, raw in files.items()}:
        raise ValueError("发行清单与包内文件摘要不一致")
    return manifest, files
