<script setup lang="ts">
defineProps<{kind:'loading'|'error'|'empty',text:string}>()
defineEmits<{retry:[]}>()
</script>
<template>
  <section class="panel state" :role="kind==='error'?'alert':'status'">
    <p>{{text}}</p>
    <button v-if="kind==='error'" class="primary" @click="$emit('retry')">重新加载</button>
    <slot />
  </section>
</template>
