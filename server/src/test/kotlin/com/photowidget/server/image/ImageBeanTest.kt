package com.photowidget.server.image

import com.photowidget.server.port.FakeImageProvider
import com.photowidget.server.port.ImageProvider
import com.photowidget.server.quota.LimitedImageProvider
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest


@SpringBootTest(properties = ["app.providers.image=auto", "OPENAI_API_KEY=", "app.data-dir=/tmp/pw-img-bean-a"])
class ImageBeanAutoNoKeyTest(@Autowired val image: ImageProvider) {
    @Test
    fun `auto 이고 키가 없으면 가짜 공급자이고 상한 데코레이터가 감싼다`() {
        assertTrue(image is LimitedImageProvider)
        assertTrue((image as LimitedImageProvider).delegate is FakeImageProvider)
    }
}

@SpringBootTest(properties = ["app.providers.image=auto", "OPENAI_API_KEY=sk-test-x", "app.data-dir=/tmp/pw-img-bean-b"])
class ImageBeanAutoKeyTest(@Autowired val image: ImageProvider) {
    @Test
    fun `auto 이고 키가 있으면 진짜 공급자이고 상한 데코레이터가 감싼다`() {
        assertTrue(image is LimitedImageProvider)
        assertTrue((image as LimitedImageProvider).delegate is OpenAiImageProvider)
    }
}

@SpringBootTest(properties = ["app.providers.image=fake", "OPENAI_API_KEY=sk-test-x", "app.data-dir=/tmp/pw-img-bean-c"])
class ImageBeanFakeForcedTest(@Autowired val image: ImageProvider) {
    @Test
    fun `fake 로 못박으면 키가 있어도 가짜`() {
        assertTrue((image as LimitedImageProvider).delegate is FakeImageProvider)
    }
}
