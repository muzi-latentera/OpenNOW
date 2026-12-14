#include "CreteIpc.h"

#include <QCoreApplication>
#include <QGuiApplication>
#include <QIcon>
#include <QImage>
#include <QJsonArray>
#include <QJsonDocument>
#include <QPixmap>
#include <QWindow>

#ifdef Q_OS_WIN
#include <windows.h>
#include <dwmapi.h>
#include <shellapi.h>
#include <dbghelp.h>
#pragma comment(lib, "shell32.lib")
#pragma comment(lib, "dbghelp.lib")
#endif
#include <QDateTime>
#include <QDir>

using namespace Qt::StringLiterals;

namespace {
constexpr int kProtocol = 1;

QString argumentValue(const QStringList &arguments, const QString &name)
{
    const int at = arguments.indexOf(name);
    if (at >= 0 && at + 1 < arguments.size()) return arguments.at(at + 1);
    // --name=value form as well
    for (const auto &argument : arguments)
        if (argument.startsWith(name + u'=')) return argument.mid(name.size() + 1);
    return {};
}
}

CreteIpc *CreteIpc::instance()
{
    static CreteIpc *ipc = new CreteIpc(QCoreApplication::instance());
    return ipc;
}

bool CreteIpc::startFromArguments(const QStringList &arguments)
{
    const QString pipe = argumentValue(arguments, u"--crete-ipc"_s);
    if (pipe.isEmpty() || pipe.startsWith(u'-')) return false;
    m_title = argumentValue(arguments, u"--crete-title"_s).left(120);
    m_iconPath = argumentValue(arguments, u"--crete-icon"_s);

    m_socket = new QLocalSocket(this);
    connect(m_socket, &QLocalSocket::readyRead, this, &CreteIpc::onReadyRead);
    connect(m_socket, &QLocalSocket::disconnected, this, [] { qWarning("CreteOS channel closed"); });
    m_socket->connectToServer(pipe);
    if (!m_socket->waitForConnected(3000)) {
        // CreteOS is not listening: run as ordinary OpenNOW rather than as a hidden window.
        qWarning("CreteOS channel %s is not available; running as ordinary OpenNOW", qUtf8Printable(pipe));
        m_socket->deleteLater();
        m_socket = nullptr;
        return false;
    }
    m_enabled = true;
    qInfo("CreteOS mode: connected to %s", qUtf8Printable(pipe));
    return true;
}

#ifdef Q_OS_WIN
namespace {
wchar_t g_dumpDirectory[MAX_PATH] = {};

LONG WINAPI writeCrashDump(EXCEPTION_POINTERS *exception)
{
    // Runs on the crashing thread: no Qt, no allocation beyond the path.
    SYSTEMTIME now;
    GetLocalTime(&now);
    wchar_t path[MAX_PATH];
    swprintf(path, MAX_PATH, L"%ls\\OpenNOW-%04d%02d%02d-%02d%02d%02d-%lu.dmp", g_dumpDirectory,
             now.wYear, now.wMonth, now.wDay, now.wHour, now.wMinute, now.wSecond, GetCurrentProcessId());
    HANDLE file = CreateFileW(path, GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (file != INVALID_HANDLE_VALUE) {
        MINIDUMP_EXCEPTION_INFORMATION info{GetCurrentThreadId(), exception, FALSE};
        MiniDumpWriteDump(GetCurrentProcess(), GetCurrentProcessId(), file,
            static_cast<MINIDUMP_TYPE>(MiniDumpWithIndirectlyReferencedMemory | MiniDumpWithThreadInfo | MiniDumpWithUnloadedModules),
            &info, nullptr, nullptr);
        CloseHandle(file);
    }
    return EXCEPTION_CONTINUE_SEARCH;
}
}
#endif

void CreteIpc::installCrashDumps()
{
#ifdef Q_OS_WIN
    const QString data = qEnvironmentVariable("OPENNOW_DATA_DIR");
    if (data.isEmpty()) return;
    const QString directory = QDir(data).filePath(QStringLiteral("crash"));
    QDir().mkpath(directory);
    const std::wstring native = QDir::toNativeSeparators(directory).toStdWString();
    if (native.size() + 1 >= MAX_PATH) return;
    wcsncpy(g_dumpDirectory, native.c_str(), MAX_PATH - 1);
    SetUnhandledExceptionFilter(writeCrashDump);
#endif
}

void CreteIpc::attachWindow(QWindow *window)
{
    if (!m_enabled || !window) return;
    m_window = window;
    if (!m_title.isEmpty()) window->setTitle(m_title);
#ifdef Q_OS_WIN
    const auto hwnd = reinterpret_cast<HWND>(window->winId());
    // Cloaked windows are still composed by DWM, so the stream renders and the first-frame time is
    // real; nothing is shown until we uncloak. Only the owning process can set this.
    BOOL cloak = TRUE;
    m_cloaked = SUCCEEDED(DwmSetWindowAttribute(hwnd, DWMWA_CLOAK, &cloak, sizeof(cloak)));
    qInfo("CreteOS mode: window cloaked until the first frame: %d", m_cloaked);
    if (!m_iconPath.isEmpty()) {
        HICON iconLarge = nullptr;
        const std::wstring path = m_iconPath.toStdWString();
        if (ExtractIconExW(path.c_str(), 0, &iconLarge, nullptr, 1) > 0 && iconLarge) {
            window->setIcon(QIcon(QPixmap::fromImage(QImage::fromHICON(iconLarge))));
            DestroyIcon(iconLarge);
        }
    }
#endif
}

void CreteIpc::uncloak()
{
#ifdef Q_OS_WIN
    if (!m_cloaked || !m_window) return;
    BOOL cloak = FALSE;
    DwmSetWindowAttribute(reinterpret_cast<HWND>(m_window->winId()), DWMWA_CLOAK, &cloak, sizeof(cloak));
    m_cloaked = false;
#endif
}

void CreteIpc::send(const QJsonObject &message)
{
    if (!m_socket || m_socket->state() != QLocalSocket::ConnectedState) return;
    QByteArray line = QJsonDocument(message).toJson(QJsonDocument::Compact);
    line.append('\n');
    m_socket->write(line);
    m_socket->flush();
}

void CreteIpc::hello(const QVariantList &settings)
{
    if (!m_enabled) return;
    send({{u"type"_s, u"hello"_s}, {u"protocol"_s, kProtocol},
          {u"pid"_s, QCoreApplication::applicationPid()},
          {u"version"_s, QCoreApplication::applicationVersion()},
          {u"settings"_s, QJsonArray::fromVariantList(settings)}});
}

void CreteIpc::stage(const QString &name, int queuePosition)
{
    if (!m_enabled || name.isEmpty()) return;
    QJsonObject message{{u"type"_s, u"stage"_s}, {u"name"_s, name}};
    if (queuePosition > 0) message.insert(u"queuePosition"_s, queuePosition);
    send(message);
}

void CreteIpc::connected()
{
    if (m_enabled) send({{u"type"_s, u"connected"_s}});
}

void CreteIpc::firstFrame()
{
    if (!m_enabled || m_firstFrame) return;
    m_firstFrame = true;
    uncloak();
    send({{u"type"_s, u"first-frame"_s}});
}

void CreteIpc::attention(const QString &reason)
{
    if (!m_enabled) return;
    // Something only the player can do in our window (sign in, a session conflict, a queue ad):
    // show it now instead of leaving it behind CreteOS's cover.
    uncloak();
    send({{u"type"_s, u"attention"_s}, {u"reason"_s, reason}});
}

void CreteIpc::error(const QString &message)
{
    if (m_enabled && !message.isEmpty()) send({{u"type"_s, u"error"_s}, {u"message"_s, message.left(300)}});
}

void CreteIpc::stats(const QVariantMap &figures)
{
    if (!m_enabled) return;
    QJsonObject message = QJsonObject::fromVariantMap(figures);
    message.insert(u"type"_s, u"stats"_s);
    send(message);
}

void CreteIpc::setting(const QString &key, const QVariant &value)
{
    if (m_enabled) send({{u"type"_s, u"setting"_s}, {u"key"_s, key}, {u"value"_s, QJsonValue::fromVariant(value)}});
}

void CreteIpc::ended(const QString &reason, const QString &message)
{
    if (!m_enabled || m_ended) return;
    m_ended = true;
    QJsonObject ending{{u"type"_s, u"ended"_s}, {u"reason"_s, reason}};
    if (!message.isEmpty()) ending.insert(u"message"_s, message.left(300));
    send(ending);
}

void CreteIpc::finish(const QString &fallbackReason)
{
    if (!m_enabled) return;
    ended(fallbackReason);
    if (m_socket && m_socket->state() == QLocalSocket::ConnectedState) m_socket->waitForBytesWritten(1000);
}

void CreteIpc::onReadyRead()
{
    m_readBuffer.append(m_socket->readAll());
    int newline;
    while ((newline = m_readBuffer.indexOf('\n')) >= 0) {
        const QByteArray line = m_readBuffer.left(newline).trimmed();
        m_readBuffer.remove(0, newline + 1);
        const auto document = QJsonDocument::fromJson(line);
        if (!document.isObject()) continue;
        const auto command = document.object();
        const auto type = command.value(u"type"_s).toString();
        if (type == u"cancel"_s) emit cancelRequested();
        else if (type == u"disconnect"_s) emit disconnectRequested(command.value(u"quitHost"_s).toBool());
        else if (type == u"set"_s) emit setRequested(command.value(u"key"_s).toString(), command.value(u"value"_s).toVariant());
        else if (type == u"reveal"_s) uncloak();
        else if (type == u"get"_s) emit settingsRequested();
    }
    if (m_readBuffer.size() > 64 * 1024) m_readBuffer.clear();
}
