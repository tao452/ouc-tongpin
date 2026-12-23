"""Configure the QQ sender once, without printing credentials or sending a message."""
import argparse
import getpass
import os
from pathlib import Path
import re
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]


def save(path, sender, password, recipient):
    if not path.is_file() or path.is_symlink():
        raise ValueError("请先初始化私有环境文件")
    if not re.fullmatch(r"[a-zA-Z0-9._-]+@qq[.]com", sender):
        raise ValueError("请输入 QQ 邮箱地址")
    if not re.fullmatch(r"[A-Za-z0-9]{12,64}", password):
        raise ValueError("请检查 QQ 邮箱 SMTP 授权码格式")
    if recipient and (not re.fullmatch(r"[a-z0-9][a-z0-9._-]{0,63}@stu[.]ouc[.]edu[.]cn", recipient)
                      or ".." in recipient or ".@" in recipient):
        raise ValueError("请输入完整的学生邮箱地址，或留空")
    settings = dict(HOST="smtp.qq.com", PORT="465", USERNAME=sender, FROM=sender,
                    PASSWORD=password, TEST_RECIPIENT=recipient)
    values = {"CAMPUS_MAIL_" + key: value for key, value in settings.items()}
    lines = [line for line in path.read_text("utf-8").splitlines()
             if line.partition("=")[0].strip().removeprefix("export ") not in values]
    lines.extend(f"{key}={value}" for key, value in values.items())
    with tempfile.TemporaryDirectory(dir=path.parent, prefix=".env.mail-") as directory:
        tmp = Path(directory) / ".env"
        with open(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n")
        os.replace(tmp, path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--standard", action="store_true", help="设置标准部署 .env，默认设置 .env.local-buddy")
    args = parser.parse_args()
    if not sys.stdin.isatty():
        parser.error("请在交互终端运行")
    target = ROOT / (".env" if args.standard else ".env.local-buddy")
    if not target.is_file():
        parser.error("请先初始化 " + target.name)
    sender = input("发件 QQ 邮箱（回车使用 3977741035@qq.com） ").strip().lower() or "3977741035@qq.com"
    password = getpass.getpass("该邮箱的 SMTP 授权码（隐藏输入） ").strip()
    recipient = input("仅允许投递到此学生邮箱（回车允许所有海大学生邮箱） ").strip().lower()
    try:
        save(target, sender, password, recipient)
    except ValueError as exc:
        parser.error(str(exc))
    print("已保存到 " + target.name + "，请按部署指南重新创建 API 容器。未发送邮件。")
