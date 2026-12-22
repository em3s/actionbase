package com.kakao.actionbase.server

import legacy.OldApi
import org.springframework.context.annotation.Import

@Import(Server::class, OldApi::class, com.kakao.actionbase.engine.queue.QueueService::class)
class ServerApplication
