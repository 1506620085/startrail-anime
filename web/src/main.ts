import {createApp} from 'vue'
import {createPinia} from 'pinia'
import {createRouter,createWebHistory} from 'vue-router'
import {VueQueryPlugin} from '@tanstack/vue-query'
import App from './App.vue'
import Dashboard from './Dashboard.vue'
import Collection from './Collection.vue'
import './theme.css'

const router = createRouter({
  history:createWebHistory(),
  scrollBehavior:(_to,_from,saved)=>saved ?? {top:0},
  routes:[
    {path:'/',component:Dashboard,meta:{title:'追番首页'}},
    {path:'/account/:mode(login|register|forgot|verify|reset|profile)',
      component:()=>import('./AccountPage.vue'),meta:{title:'星轨账号'}},
    {path:'/catalog',component:()=>import('./CatalogPage.vue'),meta:{title:'番剧库'}},
    {path:'/season',component:()=>import('./CatalogPage.vue'),meta:{title:'季度新番'}},
    {path:'/calendar',component:()=>import('./CalendarPage.vue'),meta:{title:'放送日历'}},
    {path:'/library',component:Collection,meta:{title:'我的番单'}},
    {path:'/subject/:id(\\d+)',component:()=>import('./SubjectPage.vue'),meta:{title:'番剧详情'}},
    {path:'/:pathMatch(.*)*',redirect:'/'}
  ]
})
createApp(App).use(createPinia()).use(router).use(VueQueryPlugin).mount('#app')
