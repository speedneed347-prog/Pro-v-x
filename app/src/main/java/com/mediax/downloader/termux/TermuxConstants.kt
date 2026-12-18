package com.mediax.downloader.termux

object TermuxConstants {
    const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"

    const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

    const val TERMUX_PREFIX_BIN = "/data/data/com.termux/files/usr/bin"
    const val TERMUX_HOME = "/data/data/com.termux/files/home"
    const val TERMUX_SH_PATH = "$TERMUX_PREFIX_BIN/sh"
    const val TERMUX_PYTHON_PATH = "$TERMUX_PREFIX_BIN/python3"
    const val TERMUX_YTDLP_PATH = "$TERMUX_PREFIX_BIN/yt-dlp"
    const val TERMUX_FFMPEG_PATH = "$TERMUX_PREFIX_BIN/ffmpeg"
    const val TERMUX_FFPROBE_PATH = "$TERMUX_PREFIX_BIN/ffprobe"

    const val RESULT_BUNDLE = "result"
    const val RESULT_STDOUT = "stdout"
    const val RESULT_STDOUT_ORIGINAL_LENGTH = "stdout_original_length"
    const val RESULT_STDERR = "stderr"
    const val RESULT_STDERR_ORIGINAL_LENGTH = "stderr_original_length"
    const val RESULT_EXIT_CODE = "exitCode"
    const val RESULT_ERR = "err"
    const val RESULT_ERRMSG = "errmsg"

    const val EXTRA_EXECUTION_ID = "mediax_execution_id"
}
