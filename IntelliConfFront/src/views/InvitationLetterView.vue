<script setup lang="ts">
import AuthorService from '../components/AuthorService.vue'
import { useRoute } from 'vue-router'
import { getConferenceId } from '../router/navigation'

const key = getConferenceId(useRoute().query)
</script>

<template>
  <AuthorService title="作者邀请函" hint="使用姓名和论文编号核验身份，预览并下载邀请函 PDF。" url="/invitation/author.html?conference_id=1&amp;embedded=1"
    :supported="!key || key.toUpperCase() === 'IEIR2026'" />
</template>
