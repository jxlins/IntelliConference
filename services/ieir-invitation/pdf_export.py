"""Native Word export on Windows; optional LibreOffice on other hosts."""
import os
import shutil
import subprocess
import tempfile
import threading
from pathlib import Path

ROOT = Path(__file__).resolve().parent
EXPORT_LOCK = threading.Lock()


class ExportError(RuntimeError):
    pass


def engine_status():
    configured = os.environ.get('INVITATION_SOFFICE')
    office = configured or shutil.which('soffice') or shutil.which('libreoffice')
    if office and Path(office).is_file():
        return {'available': True, 'engine': 'LibreOffice', 'executable': office}
    if os.name == 'nt':
        import winreg
        try:
            with winreg.OpenKey(winreg.HKEY_CLASSES_ROOT, r'Word.Application\CLSID'):
                return {'available': True, 'engine': 'Microsoft Word'}
        except OSError:
            pass
    return {'available': False, 'engine': None}


def export_pdf(docx):
    engine = engine_status()
    if not engine['available']:
        raise ExportError('未找到 PDF 转换工具。请安装 Microsoft Word 或配置 LibreOffice 后重新启动。')
    if not EXPORT_LOCK.acquire(timeout=2):
        raise ExportError('正在生成其他邀请函，请稍后重试。')
    try:
        with tempfile.TemporaryDirectory(prefix='invitation-pdf-') as folder:
            work = Path(folder)
            source, output = work / 'invitation.docx', work / 'invitation.pdf'
            source.write_bytes(docx)
            if engine['engine'] == 'Microsoft Word':
                command = ['powershell.exe', '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass',
                           '-File', str(ROOT / 'word_to_pdf.ps1'), '-InputPath', str(source),
                           '-OutputPath', str(output), '-PidPath', str(work / 'word.pid')]
            else:
                command = [engine['executable'], '-env:UserInstallation=' + (work / 'profile').as_uri(),
                           '--headless', '--convert-to', 'pdf:writer_pdf_Export', '--outdir', str(work), str(source)]
            try:
                result = subprocess.run(command, capture_output=True, timeout=90,
                                        creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
            except subprocess.TimeoutExpired as exc:
                # The worker records only a newly created Word process, never a pre-existing user session.
                pid_file = work / 'word.pid'
                if os.name == 'nt' and pid_file.exists():
                    pid = pid_file.read_text(encoding='utf-8-sig').strip()
                    if pid.isdigit():
                        subprocess.run(['taskkill', '/PID', pid, '/F'], capture_output=True, timeout=10,
                                       creationflags=subprocess.CREATE_NO_WINDOW)
                raise ExportError('PDF 生成超时，请关闭 Word 弹窗，检查模板后重试。') from exc
            except OSError as exc:
                raise ExportError('无法启动 PDF 转换工具，请检查本机 Word 或 LibreOffice 安装。') from exc
            if result.returncode or not output.exists():
                raise ExportError('Word 转 PDF 失败。请确认 Word 可以正常打开，并在当前登录用户的终端启动本服务后重试。')
            pdf = output.read_bytes()
            if not pdf.startswith(b'%PDF-'):
                raise ExportError('转换工具没有返回有效 PDF，请检查模板。')
            return pdf
    finally:
        EXPORT_LOCK.release()
