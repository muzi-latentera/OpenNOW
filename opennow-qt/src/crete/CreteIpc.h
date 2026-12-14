#pragma once

// CreteOS mode (`OpenNOW.exe … --crete-ipc <pipe>`): GeForce NOW built into CreteOS on Windows,
// as the CreteOS build of moonlight-qt is (see CRETE.md at the repository root).
//
// CreteOS owns what the player sees around the stream: its launch cover stays up until our first
// frame, its game menu replaces our Guide overlay and stream controls, and its own screens show
// errors. This is the private channel between the two: newline-delimited JSON over the named pipe
// CreteOS creates and names on the command line. Same envelope as moonlight-qt's (protocol 1).
//
// Client -> CreteOS
//   {"type":"hello","protocol":1,"pid":N,"version":"…","settings":[…]}
//   {"type":"stage","name":"…","queuePosition":N}   setup steps and queue (for the cover's line)
//   {"type":"attention","reason":"sign-in|conflict|ad|onboarding"}  our window is shown for the player
//   {"type":"connected"} / {"type":"first-frame"}   the window is uncloaked at the first frame
//   {"type":"error","message":"…"}
//   {"type":"setting","key":"…","value":…}
//   {"type":"ended","reason":"closed|left-running|ended|cancelled|error|exited","message":"…"}
//
// CreteOS -> client
//   {"type":"cancel"}                         stop starting (or the session) and exit
//   {"type":"disconnect","quitHost":bool}     true: Close game (release the cloud seat); false: leave it running
//   {"type":"set","key":"stats"|"mute"|"microphone"|"antiAfk"|"frameGeneration","value":bool}
//   {"type":"get"}
//   {"type":"reveal"}                         show our window now (a long queue: CreteOS hands over to it)
//
// Arguments besides --crete-ipc: --crete-title <game> (window title), --crete-icon <exe> (window icon).
// Without --crete-ipc nothing here runs and OpenNOW behaves as upstream.

#include <QObject>
#include <QJsonObject>
#include <QLocalSocket>
#include <QString>
#include <QVariant>

class QWindow;

class CreteIpc : public QObject
{
    Q_OBJECT
    Q_PROPERTY(bool enabled READ enabled CONSTANT)

public:
    static CreteIpc *instance();

    // Connects to CreteOS's pipe when --crete-ipc is given. False: ordinary OpenNOW.
    bool startFromArguments(const QStringList &arguments);
    bool enabled() const { return m_enabled; }

    // Cloaks the (still hidden) main window and gives it the game's title and CreteOS's icon.
    void attachWindow(QWindow *window);

    Q_INVOKABLE void hello(const QVariantList &settings);
    Q_INVOKABLE void stage(const QString &name, int queuePosition);
    Q_INVOKABLE void connected();
    Q_INVOKABLE void firstFrame();
    Q_INVOKABLE void attention(const QString &reason);
    Q_INVOKABLE void error(const QString &message);
    Q_INVOKABLE void setting(const QString &key, const QVariant &value);
    /** The stream's own figures every few seconds (CreteOS keeps the last ones as the game's last stream). */
    Q_INVOKABLE void stats(const QVariantMap &figures);
    Q_INVOKABLE void ended(const QString &reason, const QString &message = {});

    // CreteOS mode: an unhandled crash writes a minidump to <data>/crash/ (OPENNOW_DATA_DIR), so
    // CreteOS can say what crashed (13 Dec: one access violation in ntdll with no dump kept).
    static void installCrashDumps();

    // At exit: the last word if nothing was said, and wait for it to be written.
    void finish(const QString &fallbackReason);

signals:
    void cancelRequested();
    void disconnectRequested(bool closeGame);
    void setRequested(const QString &key, const QVariant &value);
    void settingsRequested();

private:
    explicit CreteIpc(QObject *parent = nullptr) : QObject(parent) {}
    void send(const QJsonObject &message);
    void uncloak();
    void onReadyRead();

    bool m_enabled = false;
    bool m_ended = false;
    bool m_firstFrame = false;
    bool m_cloaked = false;
    QLocalSocket *m_socket = nullptr;
    QByteArray m_readBuffer;
    QWindow *m_window = nullptr;
    QString m_title;
    QString m_iconPath;
};
