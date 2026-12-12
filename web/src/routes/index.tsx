import type { RouteObject } from 'react-router'
import { BillsPage } from './bills/BillsPage'
import { HomePage } from './home/HomePage'
import { Layout } from './layout'
import { NotFoundPage } from './not-found/NotFoundPage'

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'bills', element: <BillsPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
