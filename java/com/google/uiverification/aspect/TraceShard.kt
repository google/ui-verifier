/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.uiverification.aspect

/**
 * Identifies one shard of interaction traces: shard [index] of [total] total shards (0-based, `0 <=
 * index < total`).
 */
data class TraceShard(val index: Int, val total: Int) {
  init {
    require(total > 0) { "Shard total must be positive: $total" }
    require(index in 0 until total) { "Shard index $index must be in 0 until $total" }
  }

  override fun toString(): String = "$index/$total"

  companion object {
    /** Parses a shard specification formatted as `index/total`, e.g. `0/4`. */
    fun parse(spec: String): TraceShard {
      val trimmed = spec.trim()
      val parts = trimmed.split('/')
      require(parts.size == 2) {
        "Invalid shard specification '$spec'; expected 'index/total' (e.g. 0/4)"
      }
      val index =
        requireNotNull(parts[0].trim().toIntOrNull()) { "Bad shard index '${parts[0]}' in '$spec'" }
      val total =
        requireNotNull(parts[1].trim().toIntOrNull()) { "Bad shard total '${parts[1]}' in '$spec'" }
      return TraceShard(index, total)
    }
  }
}
