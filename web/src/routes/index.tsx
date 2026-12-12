import type { RouteObject } from 'react-router'
import { BillsPage } from './bills/BillsPage'
import { Layout } from './layout'
import { MonthPage } from './month/MonthPage'
import { NotFoundPage } from './not-found/NotFoundPage'
import { StatusPage } from './status/StatusPage'

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <MonthPage /> },
      { path: 'months/:ym', element: <MonthPage /> },
      { path: 'bills', element: <BillsPage /> },
      { path: 'status', element: <StatusPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
