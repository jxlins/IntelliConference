<script setup lang="ts">
import AuthorService from '../components/AuthorService.vue'
import { useRoute } from 'vue-router'
import { getConferenceId } from '../router/navigation'

const key = getConferenceId(useRoute().query)
</script>

<template>
  <AuthorService title="参会证明" hint="核对会议信息后，在下方获取参会证明。" url="/invitation/certificate.html"
    :supported="!key || key.toUpperCase() === 'IEIR2026'" />
</template>
