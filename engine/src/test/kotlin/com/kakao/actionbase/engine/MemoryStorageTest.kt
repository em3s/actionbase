package com.kakao.actionbase.engine

import com.kakao.actionbase.engine.storage.MemoryStorage
import com.kakao.actionbase.test.StorageContract

class MemoryStorageTest : StorageContract(MemoryStorage())
