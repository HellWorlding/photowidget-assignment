package com.photowidget.server.round

import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/** 성공한 PNG 에 알파 채널이 있는지(계약 2.5). 읽을 수 없으면 없는 것으로 본다. */
fun hasAlphaChannel(png: ByteArray): Boolean =
    try {
        ImageIO.read(ByteArrayInputStream(png))?.colorModel?.hasAlpha() == true
    } catch (e: Exception) {
        false
    }
