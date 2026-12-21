package com.github.mytv.launcher

import androidx.core.content.FileProvider

/**
 * 播放页「用其他应用打开」（v3 §14）：把推送区或存储里的文件以 content:// 交给外部播放器，只授权读取这一个文件。
 * 单独一个子类，与应用内更新的 FileProvider 分开声明。
 */
class MediaFileProvider : FileProvider()
