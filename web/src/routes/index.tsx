import type { RouteObject } from 'react-router'
import { HomePage } from './home/HomePage'
import { Layout } from './layout'
import { NotFoundPage } from './not-found/NotFoundPage'

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
